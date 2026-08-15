package kr.co.mate.mate_api.application.service.companyprofile.projection.job

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportResult
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionTargetPort
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileWorkerMetrics
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobClaim
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionPageResult
import kr.co.mate.mate_api.global.config.properties.CompanyProfileReportProjectionWorkerProperties
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.OffsetDateTime
import java.util.UUID

class ProcessCompanyProfileReportProjectionPageServiceTest {
    private val logger = LoggerFactory.getLogger(ProcessCompanyProfileReportProjectionPageService::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()

    @BeforeEach
    fun attachAppender() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        logger.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `한 tick은 bounded target page 하나를 처리하고 not-found를 benign skip한다`() {
        val claim = claim(upperBound = 20L)
        val transactionService = FakeTransactions(claim)
        val registry = SimpleMeterRegistry()
        val projected = mutableListOf<Long>()
        val service =
            service(
                transactionService = transactionService,
                targets = listOf(10L, 20L),
                registry = registry,
                projection = { companyId ->
                    projected += companyId
                    if (companyId == 10L) {
                        outcome(CompanyProfileReportProjectionOutcome.REPLAYED)
                    } else {
                        outcome(CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND)
                    }
                },
            )

        assertThat(service.processNext()).isTrue()

        val page = requireNotNull(transactionService.advancedPage)
        assertThat(projected).containsExactly(10L, 20L)
        assertThat(page.processedCompanyCount).isEqualTo(2)
        assertThat(page.failedCompanyCount).isZero()
        assertThat(page.nextCursorCompanyId).isEqualTo(20L)
        assertThat(
            registry
                .get("mate.company.profile.report.projection.pages")
                .tag("outcome", "processed")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(
            registry
                .get("mate.company.profile.report.projection.rows")
                .tag("result", "processed")
                .counter()
                .count(),
        ).isEqualTo(2.0)
    }

    @Test
    fun `bounded source anomaly는 회사 failure로 남기고 다음 target을 계속 처리한다`() {
        val claim = claim(upperBound = 20L)
        val transactionService = FakeTransactions(claim)
        val service =
            service(
                transactionService = transactionService,
                targets = listOf(10L, 20L),
                projection = { companyId ->
                    if (companyId == 10L) throw MateException(CompanyProfileProjectionErrorCode.SOURCE_LIMIT_EXCEEDED)
                    outcome(CompanyProfileReportProjectionOutcome.PROJECTED)
                },
            )

        service.processNext()

        val page = requireNotNull(transactionService.advancedPage)
        assertThat(page.processedCompanyCount).isEqualTo(1)
        assertThat(page.failedCompanyCount).isEqualTo(1)
        assertThat(page.failures.single().code).isEqualTo("SOURCE_LIMIT_EXCEEDED")
    }

    @Test
    fun `DB failure는 page retry를 기록하고 cursor advance를 호출하지 않는다`() {
        val claim = claim(upperBound = 20L)
        val transactionService = FakeTransactions(claim)
        val service =
            service(
                transactionService = transactionService,
                targets = listOf(10L),
                projection = { throw IllegalStateException("sensitive source value must not be logged") },
            )

        assertThat(service.processNext()).isTrue()

        assertThat(transactionService.failedClaim).isEqualTo(claim)
        assertThat(transactionService.advancedPage).isNull()
        assertThat(appender.list.joinToString("\n") { it.formattedMessage })
            .contains(claim.jobId.toString(), claim.snapshotId.toString(), "exceptionType=IllegalStateException")
            .doesNotContain("sensitive source value must not be logged")
    }

    @Test
    fun `expired recovery는 page row 없이 recovered outcome만 기록한다`() {
        val registry = SimpleMeterRegistry()
        val transactionService = FakeTransactions(claim = null, recovered = true)
        val service =
            service(transactionService, emptyList(), registry = registry) {
                outcome(CompanyProfileReportProjectionOutcome.PROJECTED)
            }

        assertThat(service.processNext()).isTrue()

        assertThat(
            registry
                .get("mate.company.profile.report.projection.pages")
                .tag("outcome", "recovered")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(
            registry
                .get("mate.company.profile.report.projection.rows")
                .tag("result", "processed")
                .counter()
                .count(),
        ).isZero()
    }

    @Test
    fun `stale advance false는 processed row를 commit metric으로 기록하지 않는다`() {
        val registry = SimpleMeterRegistry()
        val transactionService = FakeTransactions(claim(upperBound = 20L), advanceResult = false)
        val service =
            service(transactionService, listOf(10L, 20L), registry) {
                outcome(CompanyProfileReportProjectionOutcome.PROJECTED)
            }

        assertThat(service.processNext()).isTrue()

        assertThat(
            registry
                .get("mate.company.profile.report.projection.pages")
                .tag("outcome", "discarded")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(
            registry
                .get("mate.company.profile.report.projection.rows")
                .tag("result", "processed")
                .counter()
                .count(),
        ).isZero()
        assertThat(
            registry
                .get("mate.company.profile.report.projection.rows")
                .tag("result", "failed")
                .counter()
                .count(),
        ).isZero()
    }

    private fun service(
        transactionService: CompanyProfileReportProjectionJobTransactions,
        targets: List<Long>,
        registry: SimpleMeterRegistry = SimpleMeterRegistry(),
        projection: (Long) -> ProjectCompanyProfileFromReportResult,
    ): ProcessCompanyProfileReportProjectionPageService =
        ProcessCompanyProfileReportProjectionPageService(
            transactionService = transactionService,
            targetPort = CompanyProfileReportProjectionTargetPort { _, _, limit -> targets.take(limit) },
            projectionUseCase = ProjectCompanyProfileFromReportUseCase { command -> projection(command.companyId) },
            classifier = CompanyProfileReportProjectionOutcomeClassifier(),
            properties = CompanyProfileReportProjectionWorkerProperties(pageSize = 2),
            metrics = CompanyProfileWorkerMetrics(registry),
        )

    private fun claim(upperBound: Long) =
        CompanyProfileReportProjectionJobClaim(
            jobId = UUID.randomUUID(),
            snapshotId = UUID.randomUUID(),
            targetCompanyIdUpperBound = upperBound,
            cursorCompanyId = 0,
            pageAttemptCount = 1,
            leaseVersion = 1,
            leaseOwner = UUID.randomUUID(),
            leaseUntil = OffsetDateTime.now().plusSeconds(30),
        )

    private fun outcome(value: CompanyProfileReportProjectionOutcome) = ProjectCompanyProfileFromReportResult(value, 0, 0, 0)

    private class FakeTransactions(
        private val claim: CompanyProfileReportProjectionJobClaim?,
        private val recovered: Boolean = false,
        private val advanceResult: Boolean = true,
    ) : CompanyProfileReportProjectionJobTransactions {
        var advancedPage: CompanyProfileReportProjectionPageResult? = null
        var failedClaim: CompanyProfileReportProjectionJobClaim? = null

        override fun recoverOneExpired(): Boolean = recovered

        override fun claimNext(workerId: UUID): CompanyProfileReportProjectionJobClaim? = claim

        override fun advance(
            claim: CompanyProfileReportProjectionJobClaim,
            page: CompanyProfileReportProjectionPageResult,
        ): Boolean {
            advancedPage = page
            return advanceResult
        }

        override fun failAttempt(claim: CompanyProfileReportProjectionJobClaim): Boolean {
            failedClaim = claim
            return true
        }
    }
}

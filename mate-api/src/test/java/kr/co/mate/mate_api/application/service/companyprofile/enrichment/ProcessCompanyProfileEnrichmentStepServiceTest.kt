package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import java.util.UUID

class ProcessCompanyProfileEnrichmentStepServiceTest {
    private val logger = LoggerFactory.getLogger(ProcessCompanyProfileEnrichmentStepService::class.java) as Logger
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
    fun `exception은 safe identifiers와 type만 기록하고 retry status를 계측한다`() {
        val registry = SimpleMeterRegistry()
        val transactionService = mock(CompleteCompanyProfileEnrichmentStepService::class.java)
        val claim = claim()
        val executor =
            object : CompanyProfileEnrichmentStepExecutor {
                override val type = claim.type

                override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation =
                    throw IllegalStateException(SENSITIVE_MARKER)
            }
        `when`(transactionService.recoverOneExpiredWithResult()).thenReturn(null)
        `when`(transactionService.claimNext(anyUuid())).thenReturn(claim)
        `when`(transactionService.failAfterExceptionWithResult(claim))
            .thenReturn(CompanyProfileEnrichmentStepCommitResult.Applied(CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE))
        val service =
            ProcessCompanyProfileEnrichmentStepService(
                transactionService,
                CompanyProfileEnrichmentStepExecutorRegistry(listOf(executor)),
                CompanyProfileWorkerMetrics(registry),
            )

        assertThat(service.processNext()).isTrue()

        assertThat(
            registry
                .get("mate.company.profile.enrichment.step.executions")
                .tags(
                    "step_type",
                    claim.type.name,
                    "status",
                    "TRANSIENT_FAILURE",
                    "outcome",
                    "exception",
                    "attempt",
                    "1",
                ).counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(appender.list.joinToString("\n") { it.formattedMessage })
            .contains(claim.runId.toString(), claim.stepId.toString(), "exceptionType=IllegalStateException")
            .doesNotContain(SENSITIVE_MARKER)
    }

    @Test
    fun `stale completion은 NONE status의 discarded outcome으로 기록한다`() {
        val registry = SimpleMeterRegistry()
        val transactionService = mock(CompleteCompanyProfileEnrichmentStepService::class.java)
        val claim = claim()
        val execution = CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA)
        val executor =
            object : CompanyProfileEnrichmentStepExecutor {
                override val type = claim.type

                override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation = execution
            }
        `when`(transactionService.recoverOneExpiredWithResult()).thenReturn(null)
        `when`(transactionService.claimNext(anyUuid())).thenReturn(claim)
        `when`(transactionService.completeWithResult(claim, execution))
            .thenReturn(CompanyProfileEnrichmentStepCommitResult.Discarded)
        val service =
            ProcessCompanyProfileEnrichmentStepService(
                transactionService,
                CompanyProfileEnrichmentStepExecutorRegistry(listOf(executor)),
                CompanyProfileWorkerMetrics(registry),
            )

        assertThat(service.processNext()).isTrue()

        assertThat(
            registry
                .get("mate.company.profile.enrichment.step.executions")
                .tags(
                    "step_type",
                    claim.type.name,
                    "status",
                    "NONE",
                    "outcome",
                    "discarded",
                    "attempt",
                    "1",
                ).counter()
                .count(),
        ).isEqualTo(1.0)
    }

    @Test
    fun `recovery와 due claim이 없으면 한 tick은 false를 반환한다`() {
        val transactionService = mock(CompleteCompanyProfileEnrichmentStepService::class.java)
        `when`(transactionService.recoverOneExpiredWithResult()).thenReturn(null)
        `when`(transactionService.claimNext(anyUuid())).thenReturn(null)
        val service =
            ProcessCompanyProfileEnrichmentStepService(
                transactionService,
                CompanyProfileEnrichmentStepExecutorRegistry(emptyList()),
                CompanyProfileWorkerMetrics(SimpleMeterRegistry()),
            )

        assertThat(service.processNext()).isFalse()
    }

    @Test
    fun `expired recovery가 있으면 새 claim보다 우선하고 recovered 상태를 계측한다`() {
        val registry = SimpleMeterRegistry()
        val transactionService = mock(CompleteCompanyProfileEnrichmentStepService::class.java)
        val recovery =
            CompanyProfileEnrichmentStepRecoveryResult(
                runId = UUID.fromString("00000000-0000-0000-0000-000000000731"),
                stepId = UUID.fromString("00000000-0000-0000-0000-000000000732"),
                stepType = CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                attemptCount = 4,
                status = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
            )
        `when`(transactionService.recoverOneExpiredWithResult()).thenReturn(recovery)
        val service =
            ProcessCompanyProfileEnrichmentStepService(
                transactionService,
                CompanyProfileEnrichmentStepExecutorRegistry(emptyList()),
                CompanyProfileWorkerMetrics(registry),
            )

        assertThat(service.processNext()).isTrue()

        verify(transactionService, never()).claimNext(anyUuid())
        assertThat(
            registry
                .get("mate.company.profile.enrichment.step.executions")
                .tags(
                    "step_type",
                    recovery.stepType.name,
                    "status",
                    recovery.status.name,
                    "outcome",
                    "recovered",
                    "attempt",
                    "4",
                ).counter()
                .count(),
        ).isEqualTo(1.0)
    }

    @Test
    fun `prepared execution이 commit되면 applied terminal 상태를 계측한다`() {
        val registry = SimpleMeterRegistry()
        val transactionService = mock(CompleteCompanyProfileEnrichmentStepService::class.java)
        val claim = claim()
        val execution = CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.SUCCESS)
        val executor =
            object : CompanyProfileEnrichmentStepExecutor {
                override val type = claim.type

                override fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation = execution
            }
        `when`(transactionService.recoverOneExpiredWithResult()).thenReturn(null)
        `when`(transactionService.claimNext(anyUuid())).thenReturn(claim)
        `when`(transactionService.completeWithResult(claim, execution))
            .thenReturn(CompanyProfileEnrichmentStepCommitResult.Applied(CompanyProfileEnrichmentStepStatus.SUCCESS))
        val service =
            ProcessCompanyProfileEnrichmentStepService(
                transactionService,
                CompanyProfileEnrichmentStepExecutorRegistry(listOf(executor)),
                CompanyProfileWorkerMetrics(registry),
            )

        assertThat(service.processNext()).isTrue()

        assertThat(
            registry
                .get("mate.company.profile.enrichment.step.executions")
                .tags(
                    "step_type",
                    claim.type.name,
                    "status",
                    "SUCCESS",
                    "outcome",
                    "applied",
                    "attempt",
                    "1",
                ).counter()
                .count(),
        ).isEqualTo(1.0)
    }

    private fun claim() =
        CompanyProfileEnrichmentStepClaim(
            stepId = UUID.fromString("00000000-0000-0000-0000-000000000711"),
            runId = UUID.fromString("00000000-0000-0000-0000-000000000712"),
            type = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
            attemptCount = 1,
            leaseOwner = UUID.fromString("00000000-0000-0000-0000-000000000713"),
            triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            accountBusinessConnectionId = null,
            companyId = 7L,
        )

    private fun anyUuid(): UUID {
        any(UUID::class.java)
        return UUID.randomUUID()
    }

    private companion object {
        const val SENSITIVE_MARKER = "1234567890-RAW-COMPANY-AMOUNT-SERVICE-KEY"
    }
}

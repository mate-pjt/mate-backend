package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.BindReusableProcurementPerformanceObservationsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceCursorPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProcurementPerformanceResultPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompletedProcurementPerformanceReusePort
import kr.co.mate.mate_api.application.port.out.companyprofile.FindReusableProcurementPerformanceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsFailureCategory
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPort
import kr.co.mate.mate_api.application.port.out.companyprofile.ReusableProcurementPerformanceObservation
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompleteCompanyProfileEnrichmentStepService
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.PublicProcurementPerformancePeriodTransactionService
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.PublicProcurementPerformancePreparation
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePolicy
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigInteger
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class PublicProcurementPerformanceCompletionPersistenceTest {
    @Autowired
    private lateinit var periodTransactionService: PublicProcurementPerformancePeriodTransactionService

    @Autowired
    private lateinit var completeService: CompleteCompanyProfileEnrichmentStepService

    @Autowired
    private lateinit var cursorPort: CompanyProcurementPerformanceCursorPersistencePort

    @Autowired
    private lateinit var resultPort: CompanyProcurementPerformanceResultPersistencePort

    @Autowired
    private lateinit var reusePort: CompletedProcurementPerformanceReusePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @MockitoBean
    private lateinit var statisticsPort: PublicProcurementStatisticsPort

    private val createdRunIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanRuns() {
        createdRunIds.forEach { runId ->
            jdbc.update("DELETE FROM company_procurement_performance_period_results WHERE run_id=?", runId)
        }
        createdRunIds.forEach { runId ->
            jdbc.update("DELETE FROM company_procurement_performance_observations WHERE run_id=?", runId)
            jdbc.update("DELETE FROM company_profile_enrichment_run_requests WHERE run_id=?", runId)
            jdbc.update("DELETE FROM company_profile_enrichment_steps WHERE run_id=?", runId)
            jdbc.update("DELETE FROM company_profile_enrichment_runs WHERE id=?", runId)
        }
        createdRunIds.clear()
    }

    @Test
    fun `한 parent attempt의 transient period는 재선택하지 않고 다음 attempt에서만 다시 선택한다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        initialize(fixture)
        val first = requireNotNull(periodTransactionService.findNextCandidate(fixture.claim))
        val firstReservation = requireNotNull(periodTransactionService.renewAndReserve(fixture.claim, first))
        periodTransactionService.record(
            fixture.claim,
            firstReservation,
            PublicProcurementPerformanceResult.ProviderFailure(
                OffsetDateTime.now(),
                PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE,
            ),
        )
        recordRemainingAsNoData(fixture.claim)

        assertThat(periodTransactionService.findNextCandidate(fixture.claim)).isNull()
        assertThat(completeService.complete(fixture.claim, PublicProcurementPerformancePreparation)).isTrue()
        makeRetryDue(fixture.claim.stepId)
        val secondClaim = requireNotNull(completeService.claimNext(UUID.randomUUID()))
        val retry = requireNotNull(periodTransactionService.findNextCandidate(secondClaim))

        assertThat(retry.period.ordinal).isZero()
        assertThat(periodTransactionService.renewAndReserve(secondClaim, retry)).isNotNull()
        assertThat(periodTransactionService.findNextCandidate(secondClaim)).isNull()
    }

    @Test
    fun `fresh SUCCESS observation은 ADMIN company를 저장하고 SIGNUP은 null로 동결한다`() {
        val admin = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        recordFirstSuccess(admin)
        val adminCompanyId =
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE run_id=?",
                Long::class.java,
                admin.claim.runId,
            )
        assertThat(adminCompanyId).isEqualTo(admin.claim.companyId)

        cleanRuns()
        val signup = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.SIGNUP)
        recordFirstSuccess(signup)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations WHERE run_id=? AND company_id IS NULL",
                Long::class.java,
                signup.claim.runId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `HTTP 성공 뒤 record 전 lease를 잃으면 observation을 삽입하지 않는다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        initialize(fixture)
        val candidate = requireNotNull(periodTransactionService.findNextCandidate(fixture.claim))
        val reservation = requireNotNull(periodTransactionService.renewAndReserve(fixture.claim, candidate))
        jdbc.update(
            "UPDATE company_profile_enrichment_steps SET lease_until=last_attempt_started_at + INTERVAL '1 millisecond' WHERE id=?",
            fixture.claim.stepId,
        )

        assertThat(periodTransactionService.record(fixture.claim, reservation, found())).isFalse()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations WHERE run_id=?",
                Long::class.java,
                fixture.claim.runId,
            ),
        ).isZero()
    }

    @Test
    fun `renewal 뒤 기존 claim 객체는 갱신된 DB lease로 common completion한다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        initialize(fixture)
        recordRemainingAsNoData(fixture.claim)

        assertThat(completeService.complete(fixture.claim, PublicProcurementPerformancePreparation)).isTrue()
        assertThat(stepStatus(fixture.claim.stepId)).isEqualTo("NO_DATA")
    }

    @Test
    fun `stale owner attempt와 expired claim은 lease를 갱신하거나 period를 예약하지 못한다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        initialize(fixture)
        val candidate = requireNotNull(periodTransactionService.findNextCandidate(fixture.claim))
        val wrongOwner =
            claim(
                fixture.claim.runId,
                fixture.claim.stepId,
                fixture.claim.triggerType,
                fixture.claim.companyId,
                fixture.claim.accountBusinessConnectionId,
                fixture.claim.attemptCount,
                UUID.randomUUID(),
            )
        val wrongAttempt =
            claim(
                fixture.claim.runId,
                fixture.claim.stepId,
                fixture.claim.triggerType,
                fixture.claim.companyId,
                fixture.claim.accountBusinessConnectionId,
                2,
                fixture.claim.leaseOwner,
            )

        assertThat(periodTransactionService.renewAndReserve(wrongOwner, candidate)).isNull()
        assertThat(periodTransactionService.renewAndReserve(wrongAttempt, candidate)).isNull()
        jdbc.update(
            "UPDATE company_profile_enrichment_steps SET lease_until=last_attempt_started_at + INTERVAL '1 millisecond' WHERE id=?",
            fixture.claim.stepId,
        )
        assertThat(periodTransactionService.renewAndReserve(fixture.claim, candidate)).isNull()
        assertThat(cursorPort.findNextCallable(fixture.claim.stepId, 1)?.id).isEqualTo(candidate.id)
    }

    @Test
    fun `attempt 4 마지막 SUCCESS commit 뒤 expiry는 HTTP 없이 SUCCESS로 복구한다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, attempt = 4, expired = true)
        insertSixPeriodResults(fixture, List(6) { "SUCCESS" })

        assertThat(completeService.recoverOneExpired()).isTrue()

        assertThat(stepStatus(fixture.claim.stepId)).isEqualTo("SUCCESS")
        verifyNoInteractions(statisticsPort)
    }

    @Test
    fun `attempt 4 all NO_DATA expiry는 NO_DATA이고 success와 pending 혼합은 permanent다`() {
        val noData = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, attempt = 4, expired = true)
        insertSixPeriodResults(noData, List(6) { "NO_DATA" })
        assertThat(completeService.recoverOneExpired()).isTrue()
        assertThat(stepStatus(noData.claim.stepId)).isEqualTo("NO_DATA")

        val mixed = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, attempt = 4, expired = true)
        insertSixPeriodResults(mixed, listOf("SUCCESS", "PENDING", "NO_DATA", "NO_DATA", "NO_DATA", "NO_DATA"))
        assertThat(completeService.recoverOneExpired()).isTrue()
        assertThat(stepStatus(mixed.claim.stepId)).isEqualTo("PERMANENT_FAILURE")
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_procurement_performance_period_results WHERE step_id=? AND period_ordinal=1",
                String::class.java,
                mixed.claim.stepId,
            ),
        ).isEqualTo("PERMANENT_FAILURE")
    }

    @Test
    fun `NARA와 report attempt 4 expiry는 source hook 없이 기존 permanent로 복구한다`() {
        val nara = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, 4, true, "NARA_REGISTERED_INDUSTRIES")
        val report = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, 4, true, "G2B_CAPABILITY_REPORT")

        assertThat(completeService.recoverOneExpired()).isTrue()
        assertThat(completeService.recoverOneExpired()).isTrue()

        assertThat(stepStatus(nara.claim.stepId)).isEqualTo("PERMANENT_FAILURE")
        assertThat(stepStatus(report.claim.stepId)).isEqualTo("PERMANENT_FAILURE")
    }

    @Test
    fun `cancellation 뒤 late result는 cursor와 observation에 반영하지 않는다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.SIGNUP)
        initialize(fixture)
        val candidate = requireNotNull(periodTransactionService.findNextCandidate(fixture.claim))
        val reservation = requireNotNull(periodTransactionService.renewAndReserve(fixture.claim, candidate))
        cancelRunAndSteps(fixture.claim.runId)

        assertThat(periodTransactionService.record(fixture.claim, reservation, found())).isFalse()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations WHERE run_id=?",
                Long::class.java,
                fixture.claim.runId,
            ),
        ).isZero()
    }

    @Test
    fun `완료 run의 failed step 안 SUCCESS 완료연도는 같은 회사에서만 observation 복제 없이 재사용한다`() {
        val companyId = insertCompany()
        val source = insertCompletedSource(companyId)
        val current = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, companyId = companyId)

        initialize(current)

        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM company_procurement_performance_period_results
                WHERE step_id=? AND acquisition_mode='REUSED_COMPLETED_YEAR'
                """.trimIndent(),
                Long::class.java,
                current.claim.stepId,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                source.observationId,
            ),
        ).isEqualTo(1)

        val other = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        initialize(other)
        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM company_procurement_performance_period_results
                WHERE step_id=? AND acquisition_mode='REUSED_COMPLETED_YEAR'
                """.trimIndent(),
                Long::class.java,
                other.claim.stepId,
            ),
        ).isZero()
    }

    @Test
    fun `SIGNUP reuse는 company 소유 observation을 무시하고 ADMIN exact company만 재사용한다`() {
        val companyId = insertCompany()
        val source = insertCompletedSource(companyId)
        val businessNumber = CompanyProfileEnrichmentTargetBusinessNumber(companyBusinessNumber(companyId))
        val periods = PublicProcurementPerformancePolicy.periods(OffsetDateTime.now()).drop(1)
        val signupClaim =
            claim(
                UUID.randomUUID(),
                UUID.randomUUID(),
                CompanyProfileEnrichmentTriggerType.SIGNUP,
                null,
                UUID.randomUUID(),
                1,
                UUID.randomUUID(),
            )
        val adminClaim =
            signupClaim.copy(
                triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
                accountBusinessConnectionId = null,
                companyId = companyId,
            )

        assertThat(
            reusePort.findReusable(
                FindReusableProcurementPerformanceCommand(signupClaim, businessNumber, periods),
            ),
        ).isEmpty()
        assertThat(
            reusePort.findReusable(
                FindReusableProcurementPerformanceCommand(adminClaim, businessNumber, periods),
            ),
        ).containsExactly(ReusableProcurementPerformanceObservation(1, source.observationId))
    }

    @Test
    fun `현재 조회에서 제외된 observation은 완료연도 재사용과 결과 연결을 모두 막는다`() {
        val companyId = insertCompany()
        val source = insertCompletedSource(companyId)
        val current = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, companyId = companyId)
        val detachedAt = OffsetDateTime.now()
        jdbc.update(
            "UPDATE company_procurement_performance_observations SET detached_at=? WHERE id=?",
            detachedAt,
            source.observationId,
        )

        assertThat(
            reusePort.findReusable(
                FindReusableProcurementPerformanceCommand(
                    current.claim,
                    CompanyProfileEnrichmentTargetBusinessNumber(current.businessNumber),
                    PublicProcurementPerformancePolicy.periods(current.createdAt).drop(1),
                ),
            ),
        ).isEmpty()
        initialize(current)
        assertThrows<MateException> {
            resultPort.bindReusableObservations(reusableCommand(current.claim.stepId, 1, source.observationId))
        }
    }

    @Test
    fun `같은 step의 다음 parent attempt는 기존 exact 완료연도 reuse를 멱등 수용한다`() {
        val companyId = insertCompany()
        val source = insertCompletedSource(companyId)
        val current = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, companyId = companyId)
        initialize(current)
        val secondClaim = current.claim.copy(attemptCount = 2)
        val now = OffsetDateTime.now()
        jdbc.update(
            """
            UPDATE company_profile_enrichment_steps
            SET attempt_count=2, lease_until=?, last_attempt_started_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            now.plusSeconds(30),
            now,
            now,
            current.claim.stepId,
        )

        assertThat(
            periodTransactionService.initializeAndReuse(
                secondClaim,
                CompanyProfileEnrichmentTargetBusinessNumber(current.businessNumber),
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM company_procurement_performance_period_results
                WHERE step_id=? AND period_ordinal=1 AND acquisition_mode='REUSED_COMPLETED_YEAR'
                  AND resolved_observation_id=? AND version=1
                """.trimIndent(),
                Long::class.java,
                current.claim.stepId,
                source.observationId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `reuse는 다른 observation ID와 ordinal 기간 불일치를 거부한다`() {
        val companyId = insertCompany()
        val firstSource = insertCompletedSource(companyId)
        val otherSource = insertCompletedSource(companyId)
        val current = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, companyId = companyId)
        initialize(current)
        val attachedObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    SELECT resolved_observation_id FROM company_procurement_performance_period_results
                    WHERE step_id=? AND period_ordinal=1
                    """.trimIndent(),
                    UUID::class.java,
                    current.claim.stepId,
                ),
            )
        val differentObservationId =
            if (attachedObservationId == firstSource.observationId) otherSource.observationId else firstSource.observationId

        assertThrows<MateException> {
            resultPort.bindReusableObservations(
                reusableCommand(current.claim.stepId, 1, differentObservationId),
            )
        }
        assertThrows<MateException> {
            resultPort.bindReusableObservations(
                reusableCommand(current.claim.stepId, 2, attachedObservationId),
            )
        }
    }

    @Test
    fun `멱등 초기화는 기존 cursor 기간이 run 기준과 다르면 실패하고 추가 row를 rollback한다`() {
        val fixture = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH)
        val expected = PublicProcurementPerformancePolicy.periods(fixture.createdAt).first()
        val otherMonth =
            if (expected.end.monthValue == 1) {
                YearMonth.from(expected.end).plusMonths(1)
            } else {
                YearMonth.from(expected.end).minusMonths(1)
            }
        insertPendingPeriod(fixture, expected.copy(end = otherMonth.atEndOfMonth()))

        assertThrows<MateException> { initialize(fixture) }
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_period_results WHERE step_id=?",
                Long::class.java,
                fixture.claim.stepId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `current NO_DATA cursor는 이전 SUCCESS observation을 삭제하거나 가리지 않는다`() {
        val companyId = insertCompany()
        val previous = insertCompletedSource(companyId, currentYtd = true)
        val current = insertProcessingFixture(CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, companyId = companyId)
        initialize(current)
        val candidate = requireNotNull(periodTransactionService.findNextCandidate(current.claim))
        val reservation = requireNotNull(periodTransactionService.renewAndReserve(current.claim, candidate))
        periodTransactionService.record(current.claim, reservation, PublicProcurementPerformanceResult.NoData(OffsetDateTime.now()))

        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                previous.observationId,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations WHERE run_id=?",
                Long::class.java,
                current.claim.runId,
            ),
        ).isZero()
    }

    private fun initialize(fixture: Fixture) {
        assertThat(
            periodTransactionService.initializeAndReuse(
                fixture.claim,
                CompanyProfileEnrichmentTargetBusinessNumber(fixture.businessNumber),
            ),
        ).isTrue()
    }

    private fun reusableCommand(
        stepId: UUID,
        periodOrdinal: Int,
        observationId: UUID,
    ) = BindReusableProcurementPerformanceObservationsCommand(
        stepId = stepId,
        parentAttemptNo = 2,
        observations = listOf(ReusableProcurementPerformanceObservation(periodOrdinal, observationId)),
        now = OffsetDateTime.now(),
    )

    private fun insertPendingPeriod(
        fixture: Fixture,
        period: kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriod,
    ) {
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_period_results
                (id, run_id, step_id, period_ordinal, basis_year, period_type, period_start, period_end,
                 status, last_attempt_no, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, 0, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            fixture.claim.runId,
            fixture.claim.stepId,
            period.ordinal,
            period.basisYear,
            period.type.name,
            period.start,
            period.end,
            fixture.createdAt,
            fixture.createdAt,
        )
    }

    private fun recordFirstSuccess(fixture: Fixture) {
        initialize(fixture)
        val candidate = requireNotNull(periodTransactionService.findNextCandidate(fixture.claim))
        val reservation = requireNotNull(periodTransactionService.renewAndReserve(fixture.claim, candidate))
        assertThat(periodTransactionService.record(fixture.claim, reservation, found())).isTrue()
    }

    private fun recordRemainingAsNoData(claim: CompanyProfileEnrichmentStepClaim) {
        while (true) {
            val candidate = periodTransactionService.findNextCandidate(claim) ?: return
            val reservation = requireNotNull(periodTransactionService.renewAndReserve(claim, candidate))
            assertThat(periodTransactionService.record(claim, reservation, PublicProcurementPerformanceResult.NoData(OffsetDateTime.now())))
                .isTrue()
        }
    }

    private fun found() =
        PublicProcurementPerformanceResult.Found(
            OffsetDateTime.now(),
            PublicProcurementPerformanceValue("전체", BigInteger.ONE, BigInteger.TEN, OffsetDateTime.now()),
        )

    private fun makeRetryDue(stepId: UUID) {
        val failedAt = OffsetDateTime.now().minusSeconds(6)
        jdbc.update(
            "UPDATE company_profile_enrichment_steps SET updated_at=?, next_attempt_at=? WHERE id=?",
            failedAt,
            failedAt.plusSeconds(5),
            stepId,
        )
    }

    private fun insertSixPeriodResults(
        fixture: Fixture,
        statuses: List<String>,
    ) {
        val createdAt = fixture.createdAt
        val currentYear = createdAt.year
        statuses.forEachIndexed { ordinal, status ->
            val year = currentYear - ordinal
            val current = ordinal == 0
            val start = LocalDate.of(year, 1, 1)
            val end =
                if (current) {
                    YearMonth.of(year, createdAt.monthValue).atEndOfMonth()
                } else {
                    LocalDate.of(year, 12, 31)
                }
            val observationId = if (status == "SUCCESS") insertObservation(fixture, ordinal, start, end) else null
            val failure = if (status == "PENDING" || status == "NO_DATA" || status == "SUCCESS") null else "SAFE_FAILURE"
            val acquisition = if (status == "PENDING") null else "FRESH"
            val resolvedAt = if (status == "PENDING") null else OffsetDateTime.now().minusSeconds(2)
            jdbc.update(
                """
                INSERT INTO company_procurement_performance_period_results
                    (id, run_id, step_id, period_ordinal, basis_year, period_type,
                     period_start, period_end, status, last_attempt_no, acquisition_mode,
                     resolved_observation_id, failure_category, resolved_at, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 4, ?, ?, ?, ?, 0, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                fixture.claim.runId,
                fixture.claim.stepId,
                ordinal,
                year,
                if (current) "CURRENT_YTD" else "COMPLETED_YEAR",
                start,
                end,
                status,
                acquisition,
                observationId,
                failure,
                resolvedAt,
                fixture.createdAt,
                OffsetDateTime.now().minusSeconds(1),
            )
        }
    }

    private fun insertObservation(
        fixture: Fixture,
        ordinal: Int,
        start: LocalDate,
        end: LocalDate,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id, company_id, run_id, step_id, basis_year, period_type, period_start, period_end,
                 link_system_name, construction_contract_count, construction_contract_amount, observed_at, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, '전체', 1, 10, ?, ?)
            """.trimIndent(),
            id,
            fixture.claim.companyId,
            fixture.claim.runId,
            fixture.claim.stepId,
            start.year,
            if (ordinal == 0) "CURRENT_YTD" else "COMPLETED_YEAR",
            start,
            end,
            fixture.createdAt,
            fixture.createdAt,
        )
        return id
    }

    private fun insertCompletedSource(
        companyId: Long,
        currentYtd: Boolean = false,
    ): SourceFixture {
        val accountId = insertAccount()
        val runId = UUID.randomUUID().also(createdRunIds::add)
        val stepId = UUID.randomUUID()
        val completedAt = OffsetDateTime.now().minusMinutes(2)
        val createdAt = completedAt.minusSeconds(10)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, company_id, requested_by_account_id, trigger_type, status, total_steps,
                 completed_steps, started_at, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ADMIN_REFRESH', 'COMPLETED', 3, 3, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            createdAt.plusSeconds(1),
            completedAt,
            createdAt,
            completedAt,
        )
        insertTerminalStep(runId, "NARA_REGISTERED_INDUSTRIES", "NO_DATA", completedAt.minusNanos(2_000_000))
        insertTerminalStep(runId, "G2B_CAPABILITY_REPORT", "NO_DATA", completedAt.minusNanos(1_000_000))
        insertTerminalStep(runId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "PERMANENT_FAILURE", completedAt, stepId)
        val periodStart = LocalDate.of(createdAt.year - if (currentYtd) 0 else 1, 1, 1)
        val periodEnd =
            if (currentYtd) {
                YearMonth.of(createdAt.year, createdAt.monthValue).atEndOfMonth()
            } else {
                LocalDate.of(createdAt.year - 1, 12, 31)
            }
        val fixture =
            Fixture(
                claim = claim(runId, stepId, CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH, companyId, null, 1, UUID.randomUUID()),
                businessNumber = companyBusinessNumber(companyId),
                createdAt = createdAt,
            )
        val observationId = insertObservation(fixture, if (currentYtd) 0 else 1, periodStart, periodEnd)
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_period_results
                (id, run_id, step_id, period_ordinal, basis_year, period_type, period_start, period_end,
                 status, last_attempt_no, acquisition_mode, resolved_observation_id,
                 resolved_at, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'SUCCESS', 1, 'FRESH', ?, ?, 0, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            stepId,
            if (currentYtd) 0 else 1,
            periodStart.year,
            if (currentYtd) "CURRENT_YTD" else "COMPLETED_YEAR",
            periodStart,
            periodEnd,
            observationId,
            completedAt.minusSeconds(1),
            createdAt,
            completedAt.minusSeconds(1),
        )
        return SourceFixture(observationId)
    }

    private fun insertProcessingFixture(
        trigger: CompanyProfileEnrichmentTriggerType,
        attempt: Int = 1,
        expired: Boolean = false,
        stepType: String = "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
        companyId: Long? = null,
    ): Fixture {
        val accountId = insertAccount()
        val resolvedCompanyId = if (trigger == CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH) companyId ?: insertCompany() else null
        val businessNumber = resolvedCompanyId?.let(::companyBusinessNumber) ?: nextBusinessNumber()
        val connectionId = if (trigger == CompanyProfileEnrichmentTriggerType.SIGNUP) insertConnection(accountId, businessNumber) else null
        val runId = UUID.randomUUID().also(createdRunIds::add)
        val stepId = UUID.randomUUID()
        val leaseOwner = UUID.randomUUID()
        val now = OffsetDateTime.now()
        val createdAt = now.minusSeconds(20)
        val attemptStartedAt = now.minusSeconds(10)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, account_business_connection_id, company_id, requested_by_account_id,
                 trigger_type, status, total_steps, completed_steps, started_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'RUNNING', 3, 2, ?, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            resolvedCompanyId,
            accountId,
            trigger.name,
            createdAt.plusSeconds(1),
            createdAt,
            attemptStartedAt,
        )
        listOf(
            "NARA_REGISTERED_INDUSTRIES",
            "G2B_CAPABILITY_REPORT",
            "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
        ).filterNot { it == stepType }
            .forEachIndexed { index, terminalType ->
                insertTerminalStep(runId, terminalType, "NO_DATA", attemptStartedAt.minusNanos((2 - index) * 1_000_000L))
            }
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, lease_owner, lease_until,
                 last_attempt_started_at, created_at, updated_at)
            VALUES (?, ?, ?, 'PROCESSING', ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            stepType,
            attempt,
            leaseOwner,
            if (expired) now.minusSeconds(1) else now.plusSeconds(30),
            attemptStartedAt,
            createdAt,
            attemptStartedAt,
        )
        return Fixture(
            claim = claim(runId, stepId, trigger, resolvedCompanyId, connectionId, attempt, leaseOwner, stepType),
            businessNumber = businessNumber,
            createdAt = createdAt,
        )
    }

    private fun claim(
        runId: UUID,
        stepId: UUID,
        trigger: CompanyProfileEnrichmentTriggerType,
        companyId: Long?,
        connectionId: UUID?,
        attempt: Int,
        leaseOwner: UUID,
        stepType: String = "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
    ) = CompanyProfileEnrichmentStepClaim(
        stepId = stepId,
        runId = runId,
        type = CompanyProfileEnrichmentStepType.valueOf(stepType),
        attemptCount = attempt,
        leaseOwner = leaseOwner,
        triggerType = trigger,
        accountBusinessConnectionId = connectionId,
        companyId = companyId,
    )

    private fun insertTerminalStep(
        runId: UUID,
        type: String,
        status: String,
        completedAt: OffsetDateTime,
        stepId: UUID = UUID.randomUUID(),
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, last_attempt_started_at,
                 last_failure_category, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            type,
            status,
            completedAt.minusSeconds(1),
            if (status in setOf("IDENTITY_MISMATCH", "PERMANENT_FAILURE")) "SAFE_FAILURE" else null,
            completedAt,
            completedAt.minusSeconds(2),
            completedAt,
        )
    }

    private fun cancelRunAndSteps(runId: UUID) {
        val now = OffsetDateTime.now()
        jdbc.update(
            """
            UPDATE company_profile_enrichment_steps
            SET status='CANCELLED', next_attempt_at=NULL, lease_owner=NULL, lease_until=NULL,
                last_failure_category=NULL, completed_at=?, updated_at=?
            WHERE run_id=? AND status NOT IN ('SUCCESS','NO_DATA','IDENTITY_MISMATCH','PERMANENT_FAILURE','CANCELLED')
            """.trimIndent(),
            now,
            now,
            runId,
        )
        jdbc.update(
            "UPDATE company_profile_enrichment_runs SET status='CANCELLED', completed_steps=3, completed_at=?, updated_at=? WHERE id=?",
            now,
            now,
            runId,
        )
    }

    private fun stepStatus(stepId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_enrichment_steps WHERE id=?",
                String::class.java,
                stepId,
            ),
        )

    private fun insertConnection(
        accountId: Long,
        businessNumber: String,
    ): UUID {
        val now = OffsetDateTime.now().minusMinutes(1)
        jdbc.update(
            "INSERT INTO business_identities(business_number, status, created_at, updated_at) VALUES (?, 'UNVERIFIED', ?, ?)",
            businessNumber,
            now,
            now,
        )
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            id,
            accountId,
            businessNumber,
            now,
            now,
            now,
        )
        return id
    }

    private fun insertCompany(): Long {
        val businessNumber = nextBusinessNumber()
        val now = OffsetDateTime.now()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            now,
            now,
        )
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', 'statistics-company', ?, 'representative', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "statistics-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun companyBusinessNumber(companyId: Long): String =
        requireNotNull(jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId)).trim()

    private fun nextBusinessNumber(): String = sequence.getAndIncrement().toString().padStart(10, '0')

    private data class Fixture(
        val claim: CompanyProfileEnrichmentStepClaim,
        val businessNumber: String,
        val createdAt: OffsetDateTime,
    )

    private data class SourceFixture(
        val observationId: UUID,
    )

    private companion object {
        val sequence = AtomicLong(8_500_000_000L)
    }
}

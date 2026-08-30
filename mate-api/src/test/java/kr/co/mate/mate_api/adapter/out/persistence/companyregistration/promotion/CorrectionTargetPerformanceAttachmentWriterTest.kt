package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileStep
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CorrectionTargetPerformanceAttachmentWriterTest {
    @Autowired private lateinit var coordinator: CorrectionTargetProfileReconciliationCoordinator

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionTemplate: TransactionTemplate

    @AfterEach
    fun cleanFixtures() {
        val runScope =
            "SELECT id FROM company_profile_enrichment_runs WHERE requested_by_account_id IN " +
                "(SELECT id FROM accounts WHERE email LIKE 'c4-%')"
        jdbc.update("DELETE FROM company_procurement_performance_period_results WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_procurement_performance_observations WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_steps WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_runs WHERE id IN ($runScope)")
        jdbc.update(
            "WITH removed AS (" +
                "DELETE FROM account_business_connections WHERE account_id IN " +
                "(SELECT id FROM accounts WHERE email LIKE 'c4-%') RETURNING business_number) " +
                "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM removed)",
        )
        jdbc.update(
            "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM companies WHERE company_name='c4')",
        )
        jdbc.update("DELETE FROM companies WHERE company_name='c4'")
        jdbc.update("DELETE FROM accounts WHERE email LIKE 'c4-%'")
    }

    @Test
    fun `정정 대상 번호의 실적을 현재 회사에 한 번만 연결한다`() {
        val companyId = insertCompany()
        val source = insertSource(TARGET_NUMBER.value)
        val observationId = insertObservation(source, null)
        insertPeriodResult(source, observationId)
        val run = lockedRun(source, CompanyProfileEnrichmentStepStatus.SUCCESS)

        val first = attach(run, companyId)
        val retried = attach(run, companyId)

        assertThat(first).isEqualTo(1)
        assertThat(retried).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isEqualTo(companyId)
    }

    @Test
    fun `자료 없음 단계는 기간 결과가 남아 있어도 연결하지 않는다`() {
        val companyId = insertCompany()
        val source = insertSource(TARGET_NUMBER.value)
        val observationId = insertObservation(source, null)
        insertPeriodResult(source, observationId)

        val attached = attach(lockedRun(source, CompanyProfileEnrichmentStepStatus.NO_DATA), companyId)

        assertThat(attached).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isNull()
    }

    @Test
    fun `잠긴 가입 수집 작업의 번호가 정정 대상과 다르면 어떤 자료도 반영하지 않는다`() {
        val companyId = insertCompany()
        val source = insertSource(TARGET_NUMBER.value)
        val observationId = insertObservation(source, null)
        insertPeriodResult(source, observationId)
        val mismatched = lockedRun(source, CompanyProfileEnrichmentStepStatus.SUCCESS).copy(businessNumber = BusinessNumber("1234567890"))

        assertThatThrownBy { attach(mismatched, companyId) }.isInstanceOf(MateException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isNull()
    }

    @Test
    fun `과거 번호 관측이 정정 대상 기간 결과에 섞이면 연결하지 않는다`() {
        val companyId = insertCompany()
        val targetSource = insertSource(TARGET_NUMBER.value)
        val oldSource = insertSource("1234567890")
        val observationId = insertObservation(oldSource, null)
        insertPeriodResult(targetSource, observationId)

        assertThatThrownBy { attach(lockedRun(targetSource, CompanyProfileEnrichmentStepStatus.SUCCESS), companyId) }
            .isInstanceOf(MateException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isNull()
    }

    @Test
    fun `다른 회사에 연결된 관측은 현재 회사로 옮기지 않는다`() {
        val companyId = insertCompany()
        val otherCompanyId = insertCompany()
        val source = insertSource(TARGET_NUMBER.value)
        val observationId = insertObservation(source, otherCompanyId)
        insertPeriodResult(source, observationId)

        assertThatThrownBy { attach(lockedRun(source, CompanyProfileEnrichmentStepStatus.SUCCESS), companyId) }
            .isInstanceOf(MateException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isEqualTo(otherCompanyId)
    }

    @Test
    fun `과거 번호에서 제외한 관측은 같은 회사에도 다시 연결하지 않는다`() {
        val companyId = insertCompany()
        val targetSource = insertSource(TARGET_NUMBER.value)
        val oldSource = insertSource("1234567890")
        val observationId = insertObservation(oldSource, companyId, detachedAt = NOW)
        insertPeriodResult(targetSource, observationId)

        assertThatThrownBy { attach(lockedRun(targetSource, CompanyProfileEnrichmentStepStatus.SUCCESS), companyId) }
            .isInstanceOf(MateException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT detached_at IS NOT NULL FROM company_procurement_performance_observations WHERE id=?",
                Boolean::class.java,
                observationId,
            ),
        ).isTrue()
    }

    private fun attach(
        run: LockedSignupProfileRun,
        companyId: Long,
    ): Int =
        requireNotNull(
            transactionTemplate.execute {
                coordinator
                    .reconcile(
                        dsl,
                        LockedCompanyRegistrationProfilePromotion(run, emptyList()),
                        VerifiedCorrectionTargetBusinessNumber.fromLockedRegistrationEvidence(TARGET_NUMBER),
                        companyId,
                        NOW,
                    ).attachedPerformances
            },
        )

    private fun insertSource(businessNumber: String): Source {
        val accountId = insertAccount()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?) ON CONFLICT DO NOTHING",
            businessNumber,
            BASE,
            BASE,
        )
        val connectionId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO account_business_connections(id,account_id,business_number,status,source,connected_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE','NUMBER_ONLY',?,?,?)",
            connectionId,
            accountId,
            businessNumber,
            BASE,
            BASE,
            BASE,
        )
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,account_business_connection_id,business_number,requested_by_account_id,trigger_type,status,total_steps,completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,?, 'SIGNUP','COMPLETED',3,3,?,?,?,?)",
            runId,
            connectionId,
            businessNumber,
            accountId,
            BASE,
            BASE,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE','SUCCESS',1,?,?,?,?)",
            stepId,
            runId,
            BASE,
            BASE,
            BASE,
            BASE,
        )
        return Source(runId, stepId)
    }

    private fun insertObservation(
        source: Source,
        companyId: Long?,
        detachedAt: OffsetDateTime? = null,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_procurement_performance_observations(id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,link_system_name,construction_contract_count,construction_contract_amount,observed_at,created_at,detached_at) VALUES (?,?,?,?,2026,'CURRENT_YTD',?,?,?,?,1000,?,?,?)",
                id,
                companyId,
                source.runId,
                source.stepId,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 8, 31),
                "공공조달",
                1,
                BASE,
                BASE,
                detachedAt,
            )
        }

    private fun insertPeriodResult(
        source: Source,
        observationId: UUID,
    ) {
        jdbc.update(
            "INSERT INTO company_procurement_performance_period_results(id,run_id,step_id,period_ordinal,basis_year,period_type,period_start,period_end,status,last_attempt_no,acquisition_mode,resolved_observation_id,resolved_at,version,created_at,updated_at) VALUES (?,?,?,0,2026,'CURRENT_YTD',?,?,'SUCCESS',1,'FRESH',?,?,1,?,?)",
            UUID.randomUUID(),
            source.runId,
            source.stepId,
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 8, 31),
            observationId,
            BASE,
            BASE,
            BASE,
        )
    }

    private fun lockedRun(
        source: Source,
        status: CompanyProfileEnrichmentStepStatus,
    ): LockedSignupProfileRun =
        LockedSignupProfileRun(
            source.runId,
            UUID.randomUUID(),
            TARGET_NUMBER,
            1L,
            CompanyProfileEnrichmentRunStatus.COMPLETED,
            3,
            3,
            listOf(
                LockedSignupProfileStep(
                    UUID.randomUUID(),
                    CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    null,
                ),
                LockedSignupProfileStep(
                    UUID.randomUUID(),
                    CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    null,
                ),
                LockedSignupProfileStep(
                    source.stepId,
                    CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
                    status,
                    null,
                ),
            ),
        )

    private fun insertCompany(): Long {
        val number = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            number,
            BASE,
            BASE,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,created_at,updated_at) VALUES ('CONSTRUCTION','c4',?,'대표','LEGACY',?,?) RETURNING id",
                Long::class.java,
                number,
                BASE,
                BASE,
            ),
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "c4-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '8')
            .take(10)

    private data class Source(
        val runId: UUID,
        val stepId: UUID,
    )

    private companion object {
        val TARGET_NUMBER = BusinessNumber("1208101574")
        val BASE: OffsetDateTime = OffsetDateTime.parse("2026-08-30T00:00:00Z")
        val NOW: OffsetDateTime = BASE.plusHours(1)
    }
}

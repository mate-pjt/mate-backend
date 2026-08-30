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
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CorrectionTargetIndustryReconciliationWriterTest {
    @Autowired private lateinit var writer: CorrectionTargetIndustryReconciliationWriter

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionTemplate: TransactionTemplate

    @AfterEach
    fun cleanFixtures() {
        val companyScope = "SELECT id FROM companies WHERE company_name='c2'"
        val runScope =
            "SELECT id FROM company_profile_enrichment_runs WHERE company_id IN ($companyScope) OR " +
                "requested_by_account_id IN (SELECT id FROM accounts WHERE email LIKE 'c2-%')"
        jdbc.update("DELETE FROM company_industry_provenances WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_representative_provenances WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_representative_history WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_representative_states WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_history WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industries WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_projection_states WHERE company_id IN ($companyScope)")
        jdbc.update("DELETE FROM company_industry_observations WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_steps WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_runs WHERE id IN ($runScope)")
        jdbc.update(
            "WITH removed AS (" +
                "DELETE FROM account_business_connections WHERE account_id IN " +
                "(SELECT id FROM accounts WHERE email LIKE 'c2-%') RETURNING business_number) " +
                "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM removed)",
        )
        jdbc.update(
            "DELETE FROM business_identities WHERE business_number IN (SELECT business_number FROM companies WHERE company_name='c2')",
        )
        jdbc.update("DELETE FROM companies WHERE company_name='c2'")
        jdbc.update("DELETE FROM accounts WHERE email LIKE 'c2-%'")
    }

    @Test
    fun `닫힌 자동 업종만 target 관측으로 복원하고 사람 확정 업종과 old 근거를 보존한다`() {
        val fixture = fixture()

        val result = requireNotNull(transactionTemplate.execute { writer.reconcile(dsl, fixture.targetRun, fixture.companyId, NOW) })
        val retried =
            requireNotNull(transactionTemplate.execute { writer.reconcile(dsl, fixture.targetRun, fixture.companyId, NOW.plusMinutes(1)) })

        assertThat(result).isEqualTo(CorrectionTargetIndustryReconciliationResult(1, 1, true))
        assertThat(retried).isEqualTo(CorrectionTargetIndustryReconciliationResult.EMPTY)
        assertThat(
            jdbc.queryForMap(
                "SELECT deleted_at,value_source,source_run_id,source_observation_id,version FROM company_industries WHERE id=?",
                fixture.autoMembershipId,
            ),
        ).containsEntry("deleted_at", null)
            .containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_run_id", fixture.targetRun.id)
            .containsEntry("source_observation_id", fixture.targetObservationId)
            .containsEntry("version", 3L)
        assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM company_industries WHERE id=?",
                Boolean::class.java,
                fixture.humanMembershipId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_history WHERE company_industry_id=?",
                Long::class.java,
                fixture.autoMembershipId,
            ),
        ).isEqualTo(3L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_provenances WHERE company_industry_id=?",
                Long::class.java,
                fixture.autoMembershipId,
            ),
        ).isEqualTo(2L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_provenances WHERE company_industry_id=?",
                Long::class.java,
                fixture.humanMembershipId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_history WHERE company_industry_id=?",
                Long::class.java,
                fixture.humanMembershipId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbc.queryForMap(
                "SELECT value_source,source_run_id,deleted_at FROM company_industries WHERE company_id=? AND industry_id=?",
                fixture.companyId,
                fixture.createdIndustryId,
            ),
        ).containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_run_id", fixture.targetRun.id)
            .containsEntry("deleted_at", null)
        assertThat(
            jdbc.queryForMap(
                "SELECT representative_status,value_source,source_run_id,selected_company_industry_id FROM company_industry_representative_states WHERE company_id=?",
                fixture.companyId,
            ),
        ).containsEntry("representative_status", "SELECTED")
            .containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_run_id", fixture.targetRun.id)
            .containsEntry("selected_company_industry_id", fixture.autoMembershipId)
        assertThat(
            jdbc.queryForObject(
                "SELECT last_run_id FROM company_industry_projection_states WHERE company_id=?",
                UUID::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(fixture.targetRun.id)
    }

    @Test
    fun `target NARA 결과가 없으면 자동 영역을 만들지 않는다`() {
        val run = lockedRun(UUID.randomUUID(), UUID.randomUUID(), CompanyProfileEnrichmentStepStatus.NO_DATA)
        val result = writer.reconcile(dsl, run, Long.MAX_VALUE, NOW)
        assertThat(result).isEqualTo(CorrectionTargetIndustryReconciliationResult.EMPTY)
    }

    @Test
    fun `사용자가 확정한 대표 업종은 정정 대상 관측이 있어도 바꾸지 않는다`() {
        val fixture = fixture()
        makeRepresentativeUserConfirmed(fixture)

        val result = requireNotNull(transactionTemplate.execute { writer.reconcile(dsl, fixture.targetRun, fixture.companyId, NOW) })

        assertThat(result.representativeChanged).isFalse()
        assertThat(
            jdbc.queryForMap(
                "SELECT representative_status,value_source,selected_company_industry_id,source_run_id FROM company_industry_representative_states WHERE company_id=?",
                fixture.companyId,
            ),
        ).containsEntry("representative_status", "SELECTED")
            .containsEntry("value_source", "USER_CONFIRMED")
            .containsEntry("selected_company_industry_id", fixture.humanMembershipId)
            .containsEntry("source_run_id", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_representative_history WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(2L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_representative_provenances WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
    }

    @Test
    fun `같은 관측 근거가 다른 회사 업종에 연결되어 있으면 재요청으로 처리하지 않는다`() {
        val fixture = fixture()
        jdbc.update(
            "INSERT INTO company_industry_provenances(company_industry_id,company_id,source_run_id,source_step_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?,?)",
            fixture.humanMembershipId,
            fixture.companyId,
            fixture.targetRun.id,
            fixture.targetRun.step(CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES).id,
            fixture.targetObservationId,
            BASE,
            BASE,
        )

        assertThatThrownBy {
            transactionTemplate.execute { writer.reconcile(dsl, fixture.targetRun, fixture.companyId, NOW) }
        }.isInstanceOf(MateException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM company_industries WHERE id=?",
                Boolean::class.java,
                fixture.autoMembershipId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_history WHERE company_industry_id=?",
                Long::class.java,
                fixture.autoMembershipId,
            ),
        ).isEqualTo(2L)
    }

    private fun makeRepresentativeUserConfirmed(fixture: Fixture) {
        jdbc.update(
            "UPDATE company_industry_representative_history SET valid_to=? WHERE company_id=? AND valid_to IS NULL",
            NOW.minusMinutes(1),
            fixture.companyId,
        )
        jdbc.update(
            "UPDATE company_industry_representative_states SET representative_status='SELECTED',selected_company_industry_id=?,version=3,value_source='USER_CONFIRMED',source_run_id=NULL,source_step_id=NULL,source_observation_id=NULL,confirmed_by_account_id=?,confirmed_at=?,updated_at=? WHERE company_id=?",
            fixture.humanMembershipId,
            fixture.accountId,
            NOW.minusMinutes(1),
            NOW.minusMinutes(1),
            fixture.companyId,
        )
        jdbc.update(
            "INSERT INTO company_industry_representative_history(company_id,action,before_status,after_status,after_selected_company_industry_id,resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) VALUES (?,'UPDATE','UNDETERMINED','SELECTED',?,3,'USER_CONFIRMED',?,?,?)",
            fixture.companyId,
            fixture.humanMembershipId,
            fixture.accountId,
            NOW.minusMinutes(1),
            NOW.minusMinutes(1),
        )
    }

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val industries = jdbc.queryForList("SELECT id FROM industries ORDER BY id LIMIT 3", Long::class.java)
        val automaticIndustryId = requireNotNull(industries.getOrNull(0))
        val humanIndustryId = requireNotNull(industries.getOrNull(1))
        val createdIndustryId = requireNotNull(industries.getOrNull(2))
        val old = sourceRun(accountId, companyId, "ADMIN_REFRESH")
        val oldObservation = insertObservation(old, automaticIndustryId, 1)
        val autoMembershipId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,source_run_id,source_step_id,source_observation_id,version,confirmed_at,deleted_at,created_at,updated_at) VALUES (?,?,FALSE,'AUTO_INITIAL',?,?,?,2,?,?,?,?) RETURNING id",
                    Long::class.java,
                    companyId,
                    automaticIndustryId,
                    old.runId,
                    old.stepId,
                    oldObservation,
                    BASE,
                    BASE.plusMinutes(1),
                    BASE,
                    BASE.plusMinutes(1),
                ),
            )
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,valid_from,valid_to,created_at) VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,FALSE,1,'AUTO_INITIAL',?,?,?,?,?,?)",
            autoMembershipId,
            companyId,
            automaticIndustryId,
            old.runId,
            old.stepId,
            oldObservation,
            BASE,
            BASE.plusMinutes(1),
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,'REMOVE',TRUE,FALSE,FALSE,FALSE,2,'AUTO_INITIAL',?,?,?,?,?)",
            autoMembershipId,
            companyId,
            automaticIndustryId,
            old.runId,
            old.stepId,
            oldObservation,
            BASE.plusMinutes(1),
            BASE.plusMinutes(1),
        )
        jdbc.update(
            "INSERT INTO company_industry_provenances(company_industry_id,company_id,source_run_id,source_step_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?,?)",
            autoMembershipId,
            companyId,
            old.runId,
            old.stepId,
            oldObservation,
            BASE,
            BASE,
        )
        val humanMembershipId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,created_at,updated_at) VALUES (?,?,FALSE,'USER_CONFIRMED',?,?,1,?,?) RETURNING id",
                    Long::class.java,
                    companyId,
                    humanIndustryId,
                    accountId,
                    BASE,
                    BASE,
                    BASE,
                ),
            )
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,FALSE,1,'USER_CONFIRMED',?,?,?)",
            humanMembershipId,
            companyId,
            humanIndustryId,
            accountId,
            BASE,
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_industry_representative_states(company_id,representative_status,version,value_source,source_run_id,source_step_id,source_observation_id,confirmed_at,created_at,updated_at) VALUES (?,'UNDETERMINED',2,'AUTO_INITIAL',?,?,?,?,?,?)",
            companyId,
            old.runId,
            old.stepId,
            oldObservation,
            BASE,
            BASE,
            BASE.plusMinutes(1),
        )
        jdbc.update(
            "INSERT INTO company_industry_representative_history(company_id,action,before_status,after_status,before_selected_company_industry_id,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,valid_from,created_at) VALUES (?,'UPDATE','SELECTED','UNDETERMINED',?,2,'AUTO_INITIAL',?,?,?,?,?)",
            companyId,
            autoMembershipId,
            old.runId,
            old.stepId,
            oldObservation,
            BASE.plusMinutes(1),
            BASE.plusMinutes(1),
        )
        val target = sourceRun(accountId, null, "SIGNUP")
        val targetObservation = insertObservation(target, automaticIndustryId, 1)
        insertObservation(target, humanIndustryId, 2, representative = false)
        insertObservation(target, createdIndustryId, 3, representative = false)
        return Fixture(
            accountId,
            companyId,
            lockedRun(target.runId, target.stepId, CompanyProfileEnrichmentStepStatus.SUCCESS),
            autoMembershipId,
            humanMembershipId,
            createdIndustryId,
            targetObservation,
        )
    }

    private fun sourceRun(
        accountId: Long,
        companyId: Long?,
        trigger: String,
    ): Source {
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        val connectionId = if (trigger == "SIGNUP") insertConnection(accountId) else null
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,account_business_connection_id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,?,?,'COMPLETED',3,3,?,?,?,?)",
            runId,
            connectionId,
            companyId,
            accountId,
            trigger,
            BASE,
            BASE,
            BASE.minusSeconds(1),
            BASE,
        )
        jdbc.update(
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,'NARA_REGISTERED_INDUSTRIES','SUCCESS',1,?,?,?,?)",
            stepId,
            runId,
            BASE,
            BASE,
            BASE.minusSeconds(1),
            BASE,
        )
        return Source(runId, stepId)
    }

    private fun insertObservation(
        source: Source,
        industryId: Long,
        order: Int,
        representative: Boolean = true,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_industry_observations(run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at) VALUES (?,?,?,'4989','자동 업종',?,'자동업종','RESOLVED','CURRENT_CODE',?,?,?) RETURNING id",
                Long::class.java,
                source.runId,
                source.stepId,
                order,
                representative,
                industryId,
                BASE,
                BASE,
            ),
        )

    private fun lockedRun(
        runId: UUID,
        stepId: UUID,
        status: CompanyProfileEnrichmentStepStatus,
    ): LockedSignupProfileRun =
        LockedSignupProfileRun(
            runId,
            UUID.randomUUID(),
            BusinessNumber("1208101574"),
            1L,
            CompanyProfileEnrichmentRunStatus.COMPLETED,
            3,
            3,
            listOf(
                LockedSignupProfileStep(stepId, CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES, status, null),
                LockedSignupProfileStep(
                    UUID.randomUUID(),
                    CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    null,
                ),
                LockedSignupProfileStep(
                    UUID.randomUUID(),
                    CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE,
                    CompanyProfileEnrichmentStepStatus.NO_DATA,
                    null,
                ),
            ),
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "c2-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(): Long {
        val number = randomNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            number,
            BASE,
            BASE,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,created_at,updated_at) VALUES ('CONSTRUCTION','c2',?,'대표','LEGACY',?,?) RETURNING id",
                Long::class.java,
                number,
                BASE,
                BASE,
            ),
        )
    }

    private fun insertConnection(accountId: Long): UUID {
        val number = "1208101574"
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?) ON CONFLICT DO NOTHING",
            number,
            BASE,
            BASE,
        )
        return UUID.randomUUID().also {
            jdbc.update(
                "INSERT INTO account_business_connections(id,account_id,business_number,status,source,connected_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE','NUMBER_ONLY',?,?,?)",
                it,
                accountId,
                number,
                BASE,
                BASE,
                BASE,
            )
        }
    }

    private fun randomNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '7')
            .take(10)

    private data class Source(
        val runId: UUID,
        val stepId: UUID,
    )

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val targetRun: LockedSignupProfileRun,
        val autoMembershipId: Long,
        val humanMembershipId: Long,
        val createdIndustryId: Long,
        val targetObservationId: Long,
    )

    private companion object {
        val BASE: OffsetDateTime = OffsetDateTime.parse("2026-08-30T00:00:00Z")
        val NOW: OffsetDateTime = BASE.plusHours(1)
    }
}

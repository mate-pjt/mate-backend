package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionOutcome
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionService
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.support.companymembership.PermissiveCompanyAuthorizationTestConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, PermissiveCompanyAuthorizationTestConfiguration::class)
@Transactional
class CompanyIndustryProposalAuditCoveragePersistenceTest {
    @Autowired
    private lateinit var transactionService: CompanyProfileProposalDecisionTransactionService

    @Autowired
    private lateinit var representativeState: CompanyIndustryRepresentativePersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `non-selected membership REMOVE ACCEPT는 기존 history를 닫고 absence history를 append한다`() {
        val fixture = fixture()

        val outcome =
            transactionService.decide(
                fixture.accountId,
                fixture.companyId,
                fixture.proposalId,
                listOf(
                    CompanyProfileProposalItemDecisionCommand(
                        fixture.itemId,
                        CompanyProfileProposalDecision.ACCEPT,
                        1L,
                    ),
                ),
            )

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(
            jdbc.queryForMap(
                "SELECT is_primary,value_source,source_run_id,source_step_id,source_observation_id,version,deleted_at " +
                    "FROM company_industries WHERE id=?",
                fixture.membershipId,
            ),
        ).containsEntry("is_primary", false)
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("source_run_id", fixture.runId)
            .containsEntry("source_step_id", fixture.stepId)
            .containsEntry("source_observation_id", null)
            .containsEntry("version", 2L)
        val history =
            jdbc.queryForList(
                "SELECT action,before_active,after_active,resulting_version,source_observation_id,valid_to " +
                    "FROM company_industry_history WHERE company_industry_id=? ORDER BY resulting_version",
                fixture.membershipId,
            )
        assertThat(history).hasSize(2)
        assertThat(history[0]["action"]).isEqualTo("LEGACY_BASELINE")
        assertThat(history[0]["valid_to"]).isNotNull()
        assertThat(history[1])
            .containsEntry("action", "REMOVE")
            .containsEntry("before_active", true)
            .containsEntry("after_active", false)
            .containsEntry("resulting_version", 2L)
            .containsEntry("source_observation_id", null)
            .containsEntry("valid_to", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_provenances WHERE company_industry_id=?",
                Long::class.java,
                fixture.membershipId,
            ),
        ).isZero()
    }

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val industryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val membershipId = insertMembership(companyId, industryId, accountId)
        representativeState.lockOrCreate(companyId, NOW)
        val runId = UUID.randomUUID()
        val stepId = insertCompletedRun(companyId, accountId, runId)
        val proposalId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,status,version,detected_at,created_at,updated_at," +
                "source_type,source_run_id,source_step_id) " +
                "VALUES (?,?,'PENDING',1,?,?,?,'NARA_REGISTERED_INDUSTRIES',?,?)",
            proposalId,
            companyId,
            NOW,
            NOW,
            NOW,
            runId,
            stepId,
        )
        jdbc.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,industry_item_type," +
                "action,target_key,industry_id,before_industry_present,after_industry_present,expected_target_version," +
                "status,created_at,updated_at,version) " +
                "VALUES (?,?,?,'INDUSTRY','MEMBERSHIP','REMOVE',?,?,TRUE,FALSE,1,'PENDING',?,?,1)",
            itemId,
            proposalId,
            companyId,
            digest(),
            industryId,
            NOW,
            NOW,
        )
        return Fixture(accountId, companyId, membershipId, runId, stepId, proposalId, itemId)
    }

    private fun insertMembership(
        companyId: Long,
        industryId: Long,
        accountId: Long,
    ): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_by_account_id," +
                    "confirmed_at,version,created_at,updated_at) VALUES (?,?,FALSE,'USER_CONFIRMED',?,?,1,?,?) RETURNING id",
                Long::class.java,
                companyId,
                industryId,
                accountId,
                NOW,
                NOW,
                NOW,
            ),
        ).also { membershipId ->
            jdbc.update(
                "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active," +
                    "after_active,before_primary,after_primary,resulting_version,value_source,valid_from,created_at) " +
                    "VALUES (?,?,?,'LEGACY_BASELINE',NULL,TRUE,NULL,FALSE,1,'USER_CONFIRMED',?,?)",
                membershipId,
                companyId,
                industryId,
                NOW,
                NOW,
            )
        }

    private fun insertCompletedRun(
        companyId: Long,
        accountId: Long,
        runId: UUID,
    ): UUID {
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status,total_steps," +
                "completed_steps,started_at,completed_at,created_at,updated_at) " +
                "VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)",
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val naraStepId = UUID.randomUUID()
        listOf("NARA_REGISTERED_INDUSTRIES", "G2B_CAPABILITY_REPORT", "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
            .forEachIndexed { index, type ->
                jdbc.update(
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count," +
                        "last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,?,?,1,?,?,?,?)",
                    if (index == 0) naraStepId else UUID.randomUUID(),
                    runId,
                    type,
                    if (index == 0) "SUCCESS" else "NO_DATA",
                    NOW,
                    NOW,
                    NOW,
                    NOW,
                )
            }
        return naraStepId
    }

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "industry-audit-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(): Long {
        val businessNumber = randomBusinessNumber()
        val companyId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,representative_name," +
                        "verification_status,created_at,updated_at) " +
                        "VALUES ('CONSTRUCTION','industry-audit',?,'representative','LEGACY',?,?) RETURNING id",
                    Long::class.java,
                    businessNumber,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,?,?)",
            businessNumber,
            companyId,
            NOW,
            NOW,
        )
        return companyId
    }

    private fun digest(): String =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .repeat(2)

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '3')
            .take(10)

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val membershipId: Long,
        val runId: UUID,
        val stepId: UUID,
        val proposalId: UUID,
        val itemId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)
    }
}

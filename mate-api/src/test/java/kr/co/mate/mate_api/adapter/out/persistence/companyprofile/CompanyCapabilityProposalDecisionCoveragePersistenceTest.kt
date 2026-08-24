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
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, PermissiveCompanyAuthorizationTestConfiguration::class)
@Transactional
class CompanyCapabilityProposalDecisionCoveragePersistenceTest {
    @Autowired
    private lateinit var transactionService: CompanyProfileProposalDecisionTransactionService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `capability ADD ACCEPT는 exact report observation으로 stable current와 audit를 생성한다`() {
        val fixture = fixture(withObservation = true)
        val itemId = insertCapabilityItem(fixture, action = "ADD", expectedVersion = 0L, observationId = fixture.observationId)

        val outcome = decide(fixture, itemId)

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val current =
            jdbc.queryForMap(
                "SELECT id,amount_krw,representative_license,value_source,source_snapshot_id,source_observation_id," +
                    "version,is_active,confirmed_by_account_id FROM company_construction_capability_entries WHERE company_id=?",
                fixture.companyId,
            )
        assertThat(current)
            .containsEntry("amount_krw", BigDecimal("100"))
            .containsEntry("representative_license", true)
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("source_snapshot_id", fixture.snapshotId)
            .containsEntry("source_observation_id", fixture.observationId)
            .containsEntry("version", 1L)
            .containsEntry("is_active", true)
            .containsEntry("confirmed_by_account_id", fixture.accountId)
        assertThat(
            jdbc.queryForMap(
                "SELECT action,before_amount_krw,after_amount_krw,resulting_version,valid_to " +
                    "FROM company_construction_capability_entry_history WHERE capability_entry_id=?",
                current["id"],
            ),
        ).containsEntry("action", "ADD")
            .containsEntry("before_amount_krw", null)
            .containsEntry("after_amount_krw", BigDecimal("100"))
            .containsEntry("resulting_version", 1L)
            .containsEntry("valid_to", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_provenances " +
                    "WHERE capability_entry_id=? AND source_observation_id=?",
                Long::class.java,
                current["id"],
                fixture.observationId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `capability REMOVE ACCEPT는 exact report company absence를 검증하고 history를 닫는다`() {
        val fixture = fixture(withObservation = false)
        val entryId = insertManualCapability(fixture)
        val itemId = insertCapabilityItem(fixture, action = "REMOVE", expectedVersion = 1L, observationId = null)

        val outcome = decide(fixture, itemId)

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(
            jdbc.queryForMap(
                "SELECT amount_krw,value_source,source_snapshot_id,source_observation_id,version,is_active,deactivated_at " +
                    "FROM company_construction_capability_entries WHERE id=?",
                entryId,
            ),
        ).containsEntry("amount_krw", BigDecimal("100"))
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("source_snapshot_id", fixture.snapshotId)
            .containsEntry("source_observation_id", null)
            .containsEntry("version", 2L)
            .containsEntry("is_active", false)
        val history =
            jdbc.queryForList(
                "SELECT action,before_amount_krw,after_amount_krw,resulting_version,valid_to " +
                    "FROM company_construction_capability_entry_history WHERE capability_entry_id=? ORDER BY resulting_version",
                entryId,
            )
        assertThat(history).hasSize(2)
        assertThat(history[0]["valid_to"]).isNotNull()
        assertThat(history[1])
            .containsEntry("action", "REMOVE")
            .containsEntry("before_amount_krw", BigDecimal("100"))
            .containsEntry("after_amount_krw", null)
            .containsEntry("resulting_version", 2L)
            .containsEntry("valid_to", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_provenances WHERE capability_entry_id=?",
                Long::class.java,
                entryId,
            ),
        ).isZero()
    }

    private fun fixture(withObservation: Boolean): Fixture {
        val accountId = insertAccount()
        val businessNumber = randomBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val industryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val snapshotId = insertSnapshot()
        val reportCompanyId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) " +
                        "VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    NOW,
                ),
            )
        val observationId = if (withObservation) insertObservation(reportCompanyId, industryId) else null
        val proposalId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,source_snapshot_id,status,version,detected_at," +
                "created_at,updated_at,source_type) VALUES (?,?,?,'PENDING',1,?,?,?,'G2B_REPORT')",
            proposalId,
            companyId,
            snapshotId,
            NOW,
            NOW,
            NOW,
        )
        return Fixture(accountId, companyId, industryId, snapshotId, observationId, proposalId)
    }

    private fun insertCapabilityItem(
        fixture: Fixture,
        action: String,
        expectedVersion: Long,
        observationId: Long?,
    ): UUID =
        UUID.randomUUID().also { itemId ->
            jdbc.update(
                "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                    "display_industry_id,normalized_source_name,before_amount_krw,after_amount_krw," +
                    "before_representative_license,after_representative_license,expected_target_version," +
                    "source_capability_observation_id,status,created_at,updated_at,version) " +
                    "VALUES (?,?,?,'CAPABILITY_AMOUNT',?,?,?,'토공사업',?,?,?,?,?,?,'PENDING',?,?,1)",
                itemId,
                fixture.proposalId,
                fixture.companyId,
                action,
                digest(),
                fixture.industryId,
                if (action == "REMOVE") BigDecimal("100") else null,
                if (action == "ADD") BigDecimal("100") else null,
                if (action == "REMOVE") true else null,
                if (action == "ADD") true else null,
                expectedVersion,
                observationId,
                NOW,
                NOW,
            )
        }

    private fun insertObservation(
        reportCompanyId: Long,
        industryId: Long,
    ): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint," +
                    "raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,raw_representative_license," +
                    "representative_license,mapping_status,target_industry_id,created_at) " +
                    "VALUES (?,1,?,'토공사업','토공사업','100',100,'Y',TRUE,'CURRENT_CODE',?,?) RETURNING id",
                Long::class.java,
                reportCompanyId,
                digest(),
                industryId,
                NOW,
            ),
        )

    private fun insertManualCapability(fixture: Fixture): UUID =
        UUID.randomUUID().also { entryId ->
            jdbc.update(
                "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name," +
                    "assessment_subject_name,amount_krw,assessment_year,representative_license,value_source,version,is_active," +
                    "confirmed_by_account_id,confirmed_at,created_at,updated_at) " +
                    "VALUES (?,?,?,'토공사업','사용자 확정 공종',100,2025,TRUE,'ADMIN_MANUAL',1,TRUE,?,?,?,?)",
                entryId,
                fixture.companyId,
                fixture.industryId,
                fixture.accountId,
                NOW,
                NOW,
                NOW,
            )
            jdbc.update(
                "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id," +
                    "normalized_source_name,action,after_amount_krw,after_representative_license,after_assessment_year," +
                    "resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) " +
                    "VALUES (?,?,?,'토공사업','ADD',100,TRUE,2025,1,'ADMIN_MANUAL',?,?,?)",
                entryId,
                fixture.companyId,
                fixture.industryId,
                fixture.accountId,
                NOW,
                NOW,
            )
        }

    private fun decide(
        fixture: Fixture,
        itemId: UUID,
    ): CompanyProfileProposalDecisionTransactionOutcome =
        transactionService.decide(
            fixture.accountId,
            fixture.companyId,
            fixture.proposalId,
            listOf(CompanyProfileProposalItemDecisionCommand(itemId, CompanyProfileProposalDecision.ACCEPT, 1L)),
        )

    private fun insertSnapshot(): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                    "content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at," +
                    "processed_at,created_at,updated_at) " +
                    "VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
                id,
                "capability-decision-${UUID.randomUUID()}",
                LocalDate.of(2026, 8, 14),
                digest(),
                NOW,
                NOW,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "capability-decision-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION','decision-company',?,'representative','LEGACY') RETURNING id",
                Long::class.java,
                businessNumber,
            ),
        )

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
            .padEnd(10, '2')
            .take(10)

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val industryId: Long,
        val snapshotId: UUID,
        val observationId: Long?,
        val proposalId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)
    }
}

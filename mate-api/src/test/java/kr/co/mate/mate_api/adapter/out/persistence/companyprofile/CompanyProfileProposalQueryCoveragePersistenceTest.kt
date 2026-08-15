package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalValueReadModel
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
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
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileProposalQueryCoveragePersistenceTest {
    @Autowired
    private lateinit var queryPort: CompanyProfileProposalQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `pending page는 capability와 certification의 before current를 typed 값과 고정 순서로 읽는다`() {
        val fixture = fixture()

        val page =
            queryPort.findPage(
                CompanyProfileProposalReadQuery(
                    fixture.companyId,
                    setOf(CompanyProfileProposalStatus.PENDING),
                    offset = 0,
                    size = 2,
                ),
            )

        assertThat(page.totalElements).isEqualTo(1L)
        assertThat(page.items).hasSize(1)
        val proposal = page.items.single()
        assertThat(proposal.proposalId).isEqualTo(fixture.proposalId)
        assertThat(proposal.sourceSnapshotDate).isEqualTo(LocalDate.of(2026, 8, 14))
        assertThat(proposal.items.map { it.fieldType }).containsExactly(
            CompanyProfileProposalFieldType.CAPABILITY_AMOUNT,
            CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION,
        )

        val capability = proposal.items[0]
        assertThat(capability.target).isEqualTo(
            CompanyProfileProposalTargetReadModel.Capability(
                fixture.industryId,
                "4989",
                "지반조성ㆍ포장공사업",
                "사용자 확정 공종",
            ),
        )
        assertThat(capability.beforeValue).isEqualTo(
            CompanyProfileProposalValueReadModel.Capability(BigDecimal("500"), true, 2025),
        )
        assertThat(capability.afterValue).isNull()
        assertThat(capability.currentTargetVersion).isEqualTo(3L)
        assertThat(capability.currentValue).isEqualTo(
            CompanyProfileProposalValueReadModel.Capability(BigDecimal("500"), true, 2025),
        )
        assertThat(capability.toString())
            .contains("values=[REDACTED]")
            .doesNotContain("amountKrw", "representativeLicense", "assessmentYear")

        val certification = proposal.items[1]
        assertThat(certification.target).isEqualTo(
            CompanyProfileProposalTargetReadModel.Certification(ProcurementCompanyCertificationType.WOMEN_OWNED),
        )
        assertThat(certification.beforeValue).isEqualTo(
            CompanyProfileProposalValueReadModel.Certification(CompanyProfileCertificationStatus.YES),
        )
        assertThat(certification.afterValue).isNull()
        assertThat(certification.currentTargetVersion).isEqualTo(4L)
        assertThat(certification.currentValue).isEqualTo(
            CompanyProfileProposalValueReadModel.Certification(CompanyProfileCertificationStatus.YES),
        )
    }

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val industryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val snapshotId = insertSnapshot()
        val proposalId = UUID.randomUUID()
        insertCurrentCapability(companyId, accountId, industryId)
        insertCurrentCertification(companyId, accountId)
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
        jdbc.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "display_industry_id,normalized_source_name,before_amount_krw,before_representative_license," +
                "expected_target_version,status,created_at,updated_at,version) " +
                "VALUES (?,?,?,'CAPABILITY_AMOUNT','REMOVE',?,?,?,500,TRUE,3,'PENDING',?,?,1)",
            UUID.randomUUID(),
            proposalId,
            companyId,
            "a".repeat(64),
            industryId,
            "토공사업",
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "certification_type,before_certification_status,expected_target_version,status,created_at,updated_at,version) " +
                "VALUES (?,?,?,'PUBLIC_CERTIFICATION','REMOVE',?,'WOMEN_OWNED','YES',4,'PENDING',?,?,1)",
            UUID.randomUUID(),
            proposalId,
            companyId,
            "b".repeat(64),
            NOW,
            NOW,
        )
        return Fixture(companyId, proposalId, industryId)
    }

    private fun insertCurrentCapability(
        companyId: Long,
        accountId: Long,
        industryId: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name," +
                "assessment_subject_name,amount_krw,assessment_year,representative_license,value_source,version,is_active," +
                "confirmed_by_account_id,confirmed_at,created_at,updated_at) " +
                "VALUES (?,?,?,'토공사업','사용자 확정 공종',500,2025,TRUE,'ADMIN_MANUAL',3,TRUE,?,?,?,?)",
            UUID.randomUUID(),
            companyId,
            industryId,
            accountId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertCurrentCertification(
        companyId: Long,
        accountId: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source," +
                "version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) " +
                "VALUES (?,?,'WOMEN_OWNED','YES','ADMIN_MANUAL',4,TRUE,?,?,?,?)",
            UUID.randomUUID(),
            companyId,
            accountId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertSnapshot(): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                    "content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at," +
                    "processed_at,created_at,updated_at) " +
                    "VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
                id,
                "query-${UUID.randomUUID()}",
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
                "INSERT INTO accounts(email,password_hash,status) VALUES (?,'encoded','ACTIVE') RETURNING id",
                Long::class.java,
                "proposal-query-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION','query-company',?,'representative','LEGACY') RETURNING id",
                Long::class.java,
                randomBusinessNumber(),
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
            .padEnd(10, '1')
            .take(10)

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val companyId: Long,
        val proposalId: UUID,
        val industryId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)
    }
}

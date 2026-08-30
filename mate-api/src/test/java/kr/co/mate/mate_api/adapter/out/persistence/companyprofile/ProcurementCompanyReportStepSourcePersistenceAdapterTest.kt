package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourceResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class ProcurementCompanyReportStepSourcePersistenceAdapterTest {
    @Autowired
    private lateinit var sourcePort: ProcurementCompanyReportStepSourcePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    @DisplayName("SIGNUP은 active connection의 exact 사업자번호가 최신 authoritative snapshot에 있으면 usable이다")
    fun find_signupActiveConnectionExactCompany_returnsUsable() {
        val businessNumber = nextBusinessNumber()
        val connectionId = insertActiveConnection(businessNumber)
        val snapshotId = insertLatestProcessedSnapshot()
        val reportCompanyId = insertReportCompany(snapshotId, businessNumber)
        insertCertificationFamily(reportCompanyId)

        val claim = signupClaim(connectionId)
        jdbc.update(
            "UPDATE account_business_connections SET status='CLEARED',cleared_at=CURRENT_TIMESTAMP," +
                "clear_reason='USER_DISCONNECTED',updated_at=CURRENT_TIMESTAMP WHERE id=?",
            connectionId,
        )

        val result = sourcePort.find(claim)

        assertThat(result).isEqualTo(ProcurementCompanyReportStepSourceResult.Usable(snapshotId))
    }

    @Test
    @DisplayName("SIGNUP exact 회사가 최신 authoritative snapshot에 없으면 다른 회사 row를 사용하지 않는다")
    fun find_signupExactCompanyAbsent_returnsExactCompanyAbsent() {
        val connectionId = insertActiveConnection(nextBusinessNumber())
        val snapshotId = insertLatestProcessedSnapshot()
        val otherReportCompanyId = insertReportCompany(snapshotId, nextBusinessNumber())
        insertCertificationFamily(otherReportCompanyId)

        val result = sourcePort.find(signupClaim(connectionId))

        assertThat(result).isEqualTo(ProcurementCompanyReportStepSourceResult.ExactCompanyAbsent)
    }

    @Test
    @DisplayName("exact 회사의 인증 세 종류가 완전하지 않으면 authoritative snapshot도 invalid schema다")
    fun find_exactCompanyIncompleteCertificationFamily_returnsInvalidSchema() {
        val businessNumber = nextBusinessNumber()
        val connectionId = insertActiveConnection(businessNumber)
        val snapshotId = insertLatestProcessedSnapshot()
        val reportCompanyId = insertReportCompany(snapshotId, businessNumber)
        insertCertification(reportCompanyId, "WOMEN_OWNED")
        insertCertification(reportCompanyId, "DISABLED_OWNED")

        val result = sourcePort.find(signupClaim(connectionId))

        assertThat(result)
            .isEqualTo(ProcurementCompanyReportStepSourceResult.InvalidSchema("REPORT_CERTIFICATION_SHAPE_INVALID"))
    }

    private fun signupClaim(connectionId: UUID): CompanyProfileEnrichmentStepClaim {
        val target =
            requireNotNull(
                jdbc.queryForMap(
                    "SELECT account_id,business_number FROM account_business_connections WHERE id=?",
                    connectionId,
                ),
            )
        val runId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(" +
                "id,account_business_connection_id,business_number,requested_by_account_id,trigger_type,status," +
                "total_steps,completed_steps,created_at,updated_at) " +
                "VALUES (?,?,?,?,'SIGNUP','PENDING',3,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            runId,
            connectionId,
            target["business_number"],
            target["account_id"],
        )
        return CompanyProfileEnrichmentStepClaim(
            stepId = UUID.randomUUID(),
            runId = runId,
            type = CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
            attemptCount = 1,
            leaseOwner = UUID.randomUUID(),
            triggerType = CompanyProfileEnrichmentTriggerType.SIGNUP,
            accountBusinessConnectionId = connectionId,
            companyId = null,
        )
    }

    private fun insertActiveConnection(businessNumber: String): UUID {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "report-step-${UUID.randomUUID()}@example.com",
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) " +
                "VALUES (?, 'UNVERIFIED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            businessNumber,
        )
        return UUID.randomUUID().also { connectionId ->
            jdbc.update(
                """
                INSERT INTO account_business_connections(
                    id,account_id,business_number,status,source,connected_at,created_at,updated_at
                ) VALUES (?,?,?,'ACTIVE','NUMBER_ONLY',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """.trimIndent(),
                connectionId,
                accountId,
                businessNumber,
            )
        }
    }

    private fun insertLatestProcessedSnapshot(): UUID =
        UUID.randomUUID().also { snapshotId ->
            val processedAt = OffsetDateTime.parse("2999-12-31T00:00:00Z")
            jdbc.update(
                "INSERT INTO procurement_company_report_snapshots(" +
                    "id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count," +
                    "success_row_count,failure_row_count,duplicate_row_count,company_count,uploaded_at,processing_started_at," +
                    "processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,'2999-12-31','synthetic.tsv',?,'PROCESSED'," +
                    "1,1,0,0,1,?,?,?,?,?)",
                snapshotId,
                "report-step-${UUID.randomUUID()}",
                digest(),
                processedAt.minusSeconds(2),
                processedAt.minusSeconds(1),
                processedAt,
                processedAt.minusSeconds(2),
                processedAt,
            )
        }

    private fun insertReportCompany(
        snapshotId: UUID,
        businessNumber: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                snapshotId,
                businessNumber,
                OffsetDateTime.parse("2999-12-31T00:00:00Z"),
            ),
        )

    private fun insertCertificationFamily(reportCompanyId: Long) {
        listOf("WOMEN_OWNED", "DISABLED_OWNED", "SOCIAL_ENTERPRISE").forEach { insertCertification(reportCompanyId, it) }
    }

    private fun insertCertification(
        reportCompanyId: Long,
        type: String,
    ) {
        jdbc.update(
            "INSERT INTO procurement_company_certification_observations(" +
                "report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) " +
                "VALUES (?,1,?,'','UNKNOWN',CURRENT_TIMESTAMP)",
            reportCompanyId,
            type,
        )
    }

    private fun digest(): String =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .repeat(2)

    private fun nextBusinessNumber(): String {
        val base = (businessSequence++ % 1_000_000_000).toString().padStart(9, '0')
        val weights = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)
        var sum = base.indices.sumOf { (base[it] - '0') * weights[it] }
        sum += ((base[8] - '0') * 5) / 10
        return base + ((10 - sum % 10) % 10)
    }

    private companion object {
        var businessSequence = 860_000_000
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class ProcurementCompanyReportIngestionPersistenceTest {
    @Autowired
    private lateinit var useCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var snapshotPort: ProcurementCompanyReportSnapshotPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `synthetic UTF-16 TSV를 observation으로 저장하고 국내실적은 저장하지 않는다`() {
        val reportName = uniqueReportName()

        val result = useCase.ingest(command(reportName, SyntheticProcurementCompanyReportFixture.source()))

        assertThat(result.status).isEqualTo(ProcurementCompanyReportSnapshotStatus.PROCESSED)
        assertThat(result.totalRowCount).isEqualTo(2)
        assertThat(result.successRowCount).isEqualTo(2)
        assertThat(result.failureRowCount).isZero()
        assertThat(result.companyCount).isEqualTo(2)
        assertThat(result.contentDigestPrefix).hasSize(12)
        assertThat(snapshotPort.findLatestAuthoritative(reportName)?.id).isEqualTo(result.snapshotId)

        assertThat(count("procurement_company_report_companies", result.snapshotId)).isEqualTo(2)
        assertThat(childCount("procurement_company_capability_observations", result.snapshotId)).isEqualTo(2)
        assertThat(childCount("procurement_company_certification_observations", result.snapshotId)).isEqualTo(6)
        assertThat(
            jdbc.queryForList(
                """
                SELECT capability.raw_amount_text
                FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies company ON company.id=capability.report_company_id
                WHERE company.snapshot_id=?
                ORDER BY capability.id
                """.trimIndent(),
                String::class.java,
                result.snapshotId,
            ),
        ).containsExactly("1,234", "")
        assertThat(
            jdbc.queryForList(
                """
                SELECT capability.amount_krw
                FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies company ON company.id=capability.report_company_id
                WHERE company.snapshot_id=?
                ORDER BY capability.id
                """.trimIndent(),
                BigDecimal::class.java,
                result.snapshotId,
            ),
        ).containsExactly(BigDecimal("1234"), null)
        assertThat(
            jdbc.queryForList(
                """
                SELECT capability.mapping_status
                FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies company ON company.id=capability.report_company_id
                WHERE company.snapshot_id=?
                ORDER BY capability.id
                """.trimIndent(),
                String::class.java,
                result.snapshotId,
            ),
        ).containsExactly("CURRENT_NAME", "OFFICIAL_SUCCESSOR")
    }

    @Test
    fun `unknown regime legacy 업종은 공식 successor와 세부 공종으로 observation에 고정한다`() {
        val reportName = uniqueReportName()
        val text =
            "$HEADER\n" +
                "합성건설\t124-81-00998\t일반\t토공사업\tY\tN\tN\tN\t1,234\n"

        val result = useCase.ingest(command(reportName, SyntheticProcurementCompanyReportFixture.source(text)))

        val observation =
            jdbc.queryForMap(
                """
                SELECT capability.mapping_status,
                       industry.code AS target_code,
                       capability.resolved_display_subcategory_name,
                       capability.industry_reference_mapping_id
                FROM procurement_company_capability_observations capability
                JOIN procurement_company_report_companies report_company
                  ON report_company.id=capability.report_company_id
                JOIN industries industry ON industry.id=capability.target_industry_id
                WHERE report_company.snapshot_id=?
                """.trimIndent(),
                result.snapshotId,
            )
        assertThat(observation)
            .containsEntry("mapping_status", "OFFICIAL_SUCCESSOR")
            .containsEntry("target_code", "4989")
            .containsEntry("resolved_display_subcategory_name", "토공사")
        assertThat(observation["industry_reference_mapping_id"]).isNotNull()
    }

    @Test
    fun `recoverable field 오류는 식별 원문 없이 failure로 남고 partial은 authoritative가 아니다`() {
        val reportName = uniqueReportName()
        val text =
            "$HEADER\n" +
                "합성건설\t124-81-00998\t일반\t지반조성·포장공사업\tY\tY\tN\t\t1,234\n" +
                "민감회사\tSECRET-BUSINESS\t일반\t토공사업\tN\tN\tN\tN\t900\n"

        val result = useCase.ingest(command(reportName, SyntheticProcurementCompanyReportFixture.source(text)))

        assertThat(result.status).isEqualTo(ProcurementCompanyReportSnapshotStatus.PARTIALLY_PROCESSED)
        assertThat(result.successRowCount).isEqualTo(1)
        assertThat(result.failureRowCount).isEqualTo(1)
        assertThat(snapshotPort.findLatestAuthoritative(reportName)).isNull()
        val failure =
            jdbc.queryForMap(
                """
                SELECT source_row_number, error_code, field_name, failure_message, evidence_digest_prefix
                FROM procurement_company_report_failures
                WHERE snapshot_id=?
                """.trimIndent(),
                result.snapshotId,
            )
        assertThat(failure)
            .containsEntry("error_code", "INVALID_BUSINESS_NUMBER")
            .containsEntry("field_name", "사업자등록번호")
        assertThat(failure["evidence_digest_prefix"].toString()).hasSize(12)
        assertThat(failure.toString()).doesNotContain("SECRET-BUSINESS", "민감회사")
    }

    @Test
    fun `structural parse 400은 별도 transaction의 FAILED snapshot을 남긴다`() {
        val reportName = uniqueReportName()
        val invalidHeader = HEADER.replace("시공능력평가금액", "추정별칭")

        val exception =
            assertThrows<MateException> {
                useCase.ingest(command(reportName, SyntheticProcurementCompanyReportFixture.source("$invalidHeader\n")))
            }

        assertThat(exception.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT)
        val snapshot =
            jdbc.queryForMap(
                "SELECT status, failure_code FROM procurement_company_report_snapshots WHERE report_name=?",
                reportName,
            )
        assertThat(snapshot)
            .containsEntry("status", "FAILED")
            .containsEntry("failure_code", "REQUIRED_HEADER_NOT_FOUND")
    }

    private fun command(
        reportName: String,
        source: kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource,
    ) = IngestProcurementCompanyReportCommand(
        idempotencyKey = UUID.randomUUID(),
        reportName = reportName,
        snapshotDate = LocalDate.of(2026, 1, 1),
        uploadSource = source,
    )

    private fun count(
        table: String,
        snapshotId: UUID,
    ): Int =
        requireNotNull(
            jdbc.queryForObject("SELECT count(*) FROM $table WHERE snapshot_id=?", Int::class.java, snapshotId),
        )

    private fun childCount(
        table: String,
        snapshotId: UUID,
    ): Int =
        requireNotNull(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM $table child
                JOIN procurement_company_report_companies company ON company.id=child.report_company_id
                WHERE company.snapshot_id=?
                """.trimIndent(),
                Int::class.java,
                snapshotId,
            ),
        )

    private fun uniqueReportName(): String = "report-${UUID.randomUUID()}"

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
    }
}

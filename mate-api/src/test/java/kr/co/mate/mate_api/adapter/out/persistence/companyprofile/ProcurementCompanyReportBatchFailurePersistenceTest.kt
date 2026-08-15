package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportBatchWriteResult
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportObservationWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.WriteProcurementCompanyReportObservationsCommand
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, FailingObservationWritePortConfiguration::class)
@TestPropertySource(properties = ["mate.company-profile.report-ingestion.batch-size=1"])
class ProcurementCompanyReportBatchFailurePersistenceTest {
    @Autowired
    private lateinit var useCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var snapshotPort: ProcurementCompanyReportSnapshotPersistencePort

    @Autowired
    private lateinit var failingWritePort: FailingSecondObservationWritePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun resetFailurePort() {
        failingWritePort.reset()
    }

    @Test
    fun `second batch persistence failure는 first batch child를 남기고 snapshot을 FAILED non-authoritative로 만든다`() {
        val reportName = "batch-failure-${UUID.randomUUID()}"
        val text =
            buildString {
                appendLine(HEADER)
                appendLine(row("지반조성·포장공사업", "100"))
                appendLine(row("포장공사업", "200"))
            }

        val exception =
            assertThrows<MateException> {
                useCase.ingest(
                    IngestProcurementCompanyReportCommand(
                        idempotencyKey = UUID.randomUUID(),
                        reportName = reportName,
                        snapshotDate = LocalDate.of(2026, 1, 1),
                        uploadSource = SyntheticProcurementCompanyReportFixture.source(text),
                    ),
                )
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        val snapshot =
            jdbc.queryForMap(
                """
                SELECT id, status, total_row_count, success_row_count, company_count, failure_code
                FROM procurement_company_report_snapshots WHERE report_name=?
                """.trimIndent(),
                reportName,
            )
        assertThat(snapshot)
            .containsEntry("status", "FAILED")
            .containsEntry("total_row_count", 1)
            .containsEntry("success_row_count", 1)
            .containsEntry("company_count", 1)
            .containsEntry("failure_code", "OBSERVATION_WRITE_FAILED")
        val snapshotId = snapshot.getValue("id") as UUID
        assertThat(snapshotPort.findLatestAuthoritative(reportName)).isNull()
        assertThat(childCount("procurement_company_capability_observations", snapshotId)).isEqualTo(1)
        assertThat(childCount("procurement_company_certification_observations", snapshotId)).isEqualTo(3)
    }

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

    private fun row(
        industry: String,
        amount: String,
    ) = "합성회사\t124-81-00998\t일반\t$industry\tY\tN\tN\t\t$amount"

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
    }
}

@TestConfiguration(proxyBeanMethods = false)
class FailingObservationWritePortConfiguration {
    @Bean
    @Primary
    fun failingSecondObservationWritePort(
        delegate: ProcurementCompanyReportObservationPersistenceAdapter,
    ): FailingSecondObservationWritePort = FailingSecondObservationWritePort(delegate)
}

class FailingSecondObservationWritePort(
    private val delegate: ProcurementCompanyReportObservationPersistenceAdapter,
) : ProcurementCompanyReportObservationWritePort {
    private val calls = AtomicInteger()

    override fun write(command: WriteProcurementCompanyReportObservationsCommand): ProcurementCompanyReportBatchWriteResult {
        if (calls.incrementAndGet() == 2) throw IllegalStateException("synthetic persistence failure")
        return delegate.write(command)
    }

    fun reset() {
        calls.set(0)
    }
}

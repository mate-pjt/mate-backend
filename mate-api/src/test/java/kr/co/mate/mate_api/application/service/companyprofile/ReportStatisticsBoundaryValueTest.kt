package kr.co.mate.mate_api.application.service.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID

class ReportStatisticsBoundaryValueTest {
    @Test
    fun `business target과 statistics query는 식별자를 숨기고 역전 기간을 거부한다`() {
        val target = CompanyProfileEnrichmentTargetBusinessNumber("1234567891")
        val query = PublicProcurementPerformanceQuery(target, YearMonth.of(2026, 1), YearMonth.of(2026, 8))

        assertThat(target.toString()).doesNotContain(target.value)
        assertThat(query.toString()).doesNotContain(target.value)
        assertThrows<IllegalArgumentException> { CompanyProfileEnrichmentTargetBusinessNumber("123-45-67891") }
        assertThrows<IllegalArgumentException> {
            PublicProcurementPerformanceQuery(target, YearMonth.of(2026, 8), YearMonth.of(2026, 7))
        }
    }

    @Test
    fun `statistics value는 bounded 정수와 원천명만 허용하고 문자열에서 값을 숨긴다`() {
        val value =
            PublicProcurementPerformanceValue(
                linkSystemName = "공공조달",
                constructionContractCount = BigInteger("9007199254740993"),
                constructionContractAmount = BigInteger("123456789012345678901234567890"),
                observedAt = NOW,
            )

        assertThat(value.toString()).doesNotContain("공공조달", "9007199254740993", "123456789012345678901234567890")
        assertThrows<IllegalArgumentException> {
            PublicProcurementPerformanceValue("bad\nname", BigInteger.ZERO, BigInteger.ZERO, NOW)
        }
        assertThrows<IllegalArgumentException> {
            PublicProcurementPerformanceValue("공공조달", BigInteger.valueOf(-1), BigInteger.ZERO, NOW)
        }
        assertThrows<IllegalArgumentException> {
            PublicProcurementPerformanceValue("공공조달", BigInteger.ZERO, BigInteger.TEN.pow(30), NOW)
        }
    }

    @Test
    fun `report ingest command 문자열은 report name과 upload metadata를 숨긴다`() {
        val command =
            IngestProcurementCompanyReportCommand(
                idempotencyKey = UUID.randomUUID(),
                reportName = "SECRET-REPORT-NAME",
                snapshotDate = LocalDate.of(2026, 8, 15),
                uploadSource =
                    object : ReopenableProcurementCompanyReportUploadSource {
                        override val declaredSizeBytes: Long = 6
                        override val originalFilename: String = "secret.csv"

                        override fun openStream() = ByteArrayInputStream("secret".toByteArray())
                    },
            )

        assertThat(command.toString()).doesNotContain("SECRET-REPORT-NAME", "secret.csv", "secret")
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T12:00:00+09:00")
    }
}

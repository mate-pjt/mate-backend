package kr.co.mate.mate_api.domain.companyprofile.report

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ProcurementCompanyReportSnapshotPolicyTest {
    private val policy =
        ProcurementCompanyReportIngestionPolicy(
            Clock.fixed(Instant.parse("2026-08-14T00:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `PROCESSED만 authoritative이고 row 집계가 terminal status를 결정한다`() {
        assertThat(ProcurementCompanyReportSnapshotStatus.PROCESSED.authoritative).isTrue()
        assertThat(
            ProcurementCompanyReportSnapshotStatus.entries
                .filterNot { it == ProcurementCompanyReportSnapshotStatus.PROCESSED }
                .map { it.authoritative },
        ).containsOnly(false)
        assertThat(ProcurementCompanyReportSnapshotPolicy.terminalStatus(1, 0))
            .isEqualTo(ProcurementCompanyReportSnapshotStatus.PROCESSED)
        assertThat(ProcurementCompanyReportSnapshotPolicy.terminalStatus(1, 1))
            .isEqualTo(ProcurementCompanyReportSnapshotStatus.PARTIALLY_PROCESSED)
        assertThat(ProcurementCompanyReportSnapshotPolicy.terminalStatus(0, 1))
            .isEqualTo(ProcurementCompanyReportSnapshotStatus.FAILED)
    }

    @Test
    fun `snapshot date는 D minus 1까지만 허용하고 확인되지 않은 report date 대조는 하지 않는다`() {
        policy.validateMetadata("UI-ADOAAA-010R", LocalDate.of(2026, 8, 13))

        assertThatThrownBy {
            policy.validateMetadata("UI-ADOAAA-010R", LocalDate.of(2026, 8, 14))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `original filename은 fingerprint와 분리된 bounded basename으로 만든다`() {
        val longFilename = "x".repeat(300) + ".csv"

        assertThat(policy.safeOriginalFilename("../folder\\report\u0000.csv")).isEqualTo("report.csv")
        assertThat(policy.safeOriginalFilename(longFilename)).hasSize(255)
        assertThat(policy.safeOriginalFilename(null)).isEqualTo("procurement-company-report.tsv")
    }
}

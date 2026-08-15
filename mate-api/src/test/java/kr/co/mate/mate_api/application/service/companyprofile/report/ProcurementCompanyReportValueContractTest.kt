package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFailureWriteModel
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFingerprint
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.WriteProcurementCompanyReportObservationsCommand
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

class ProcurementCompanyReportValueContractTest {
    @Test
    fun `observation write command는 row failure 원문을 문자열 표현에서 숨긴다`() {
        val command =
            WriteProcurementCompanyReportObservationsCommand(
                snapshotId = SNAPSHOT_ID,
                rows = emptyList(),
                failures =
                    listOf(
                        ProcurementCompanyReportFailureWriteModel(
                            sourceRowNumber = 2,
                            errorCode = "INVALID_FIELD",
                            fieldName = "면허업종",
                            failureMessage = "안전한 오류",
                            evidenceDigestPrefix = "abcdef12",
                        ),
                    ),
                createdAt = CREATED_AT,
            )

        assertThat(command.toString())
            .isEqualTo(
                "WriteProcurementCompanyReportObservationsCommand(snapshotId=$SNAPSHOT_ID, rowCount=0, " +
                    "failureCount=1, observations=[REDACTED])",
            )
    }

    @Test
    fun `snapshot read model은 fingerprint를 전달하지만 문자열 표현에서는 숨긴다`() {
        val fingerprint =
            ProcurementCompanyReportFingerprint(
                reportName = "합성 보고서",
                snapshotDate = LocalDate.of(2026, 8, 14),
                contentSha256 = "a".repeat(64),
            )
        val snapshot =
            ProcurementCompanyReportSnapshotReadModel(
                id = SNAPSHOT_ID,
                fingerprint = fingerprint,
                status = ProcurementCompanyReportSnapshotStatus.PROCESSED,
                totalRowCount = 5,
                successRowCount = 3,
                failureRowCount = 1,
                duplicateRowCount = 1,
                companyCount = 2,
            )

        assertThat(snapshot.fingerprint).isSameAs(fingerprint)
        assertThat(snapshot.toString())
            .isEqualTo(
                "ProcurementCompanyReportSnapshotReadModel(id=$SNAPSHOT_ID, status=PROCESSED, totalRowCount=5, " +
                    "successRowCount=3, failureRowCount=1, duplicateRowCount=1, companyCount=2, " +
                    "fingerprint=[REDACTED])",
            )
    }

    private companion object {
        val SNAPSHOT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000123")
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
    }
}

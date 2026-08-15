package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import java.io.InputStream
import java.time.LocalDate
import java.util.UUID

/** 같은 multipart file을 digest와 parser가 각각 bounded stream으로 다시 열 수 있게 하는 input 경계다. */
interface ReopenableProcurementCompanyReportUploadSource {
    val declaredSizeBytes: Long?
    val originalFilename: String?

    /** 호출할 때마다 처음 위치의 새 stream을 열며 호출자가 닫는다. */
    fun openStream(): InputStream
}

/** internal 운영자가 보고서 snapshot을 적재할 때 전달하는 command다. */
data class IngestProcurementCompanyReportCommand(
    val idempotencyKey: UUID,
    val reportName: String,
    val snapshotDate: LocalDate,
    val uploadSource: ReopenableProcurementCompanyReportUploadSource,
) {
    /** filename과 file 내용이 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String =
        "IngestProcurementCompanyReportCommand(idempotencyKey=$idempotencyKey, reportName=[REDACTED], " +
            "snapshotDate=$snapshotDate, upload=[REDACTED])"
}

/** 보고서 ingest가 생성하거나 replay한 snapshot 결과다. */
data class IngestProcurementCompanyReportResult(
    val snapshotId: UUID,
    val status: ProcurementCompanyReportSnapshotStatus,
    val totalRowCount: Int,
    val successRowCount: Int,
    val failureRowCount: Int,
    val duplicateRowCount: Int,
    val companyCount: Int,
    val contentDigestPrefix: String,
    val replayed: Boolean,
)

/** 조달업체 보고서 multipart 한 건을 snapshot observation으로 적재한다. */
fun interface IngestProcurementCompanyReportUseCase {
    /** file metadata와 내용을 검증하고 처리 결과 snapshot을 반환한다. */
    fun ingest(command: IngestProcurementCompanyReportCommand): IngestProcurementCompanyReportResult
}

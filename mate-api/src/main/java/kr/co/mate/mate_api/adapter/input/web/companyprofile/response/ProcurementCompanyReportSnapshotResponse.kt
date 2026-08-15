package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportResult
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import java.util.UUID

/** internal report upload 결과를 반환하는 HTTP response DTO다. */
data class ProcurementCompanyReportSnapshotResponse(
    val snapshotId: UUID,
    @field:Schema(description = "snapshot 처리 상태", example = "PROCESSED")
    val status: ProcurementCompanyReportSnapshotStatus,
    @field:Schema(description = "읽은 전체 logical data row 수", example = "100")
    val totalRowCount: Int,
    @field:Schema(description = "성공 처리 row 수", example = "96")
    val successRowCount: Int,
    @field:Schema(description = "격리된 실패 row 수", example = "2")
    val failureRowCount: Int,
    @field:Schema(description = "semantic 중복 row 수", example = "2")
    val duplicateRowCount: Int,
    @field:Schema(description = "snapshot 안의 distinct 회사 수", example = "80")
    val companyCount: Int,
    @field:Schema(description = "응답 확인용 SHA-256 prefix. full digest가 아님", example = "0123456789ab")
    val contentDigestPrefix: String,
    @field:Schema(description = "동일 요청 replay 여부", example = "false")
    val replayed: Boolean,
)

/** application result를 raw observation이 없는 HTTP response로 변환한다. */
fun IngestProcurementCompanyReportResult.toResponse() =
    ProcurementCompanyReportSnapshotResponse(
        snapshotId = snapshotId,
        status = status,
        totalRowCount = totalRowCount,
        successRowCount = successRowCount,
        failureRowCount = failureRowCount,
        duplicateRowCount = duplicateRowCount,
        companyCount = companyCount,
        contentDigestPrefix = contentDigestPrefix,
        replayed = replayed,
    )

package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command

import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import java.time.OffsetDateTime
import java.util.UUID

/**
 * source payload 처리를 성공 또는 부분 성공으로 완료하기 위한 repository command다.
 *
 * processingToken은 완료 직전까지 현재 worker의 작업권이 유효한지 확인하는 fencing 값이다.
 */
data class SourcePayloadCompleteCommand(
    val sourcePayloadId: Long,
    val processingToken: UUID,
    val status: SourcePayloadStatus,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val completedAt: OffsetDateTime,
)

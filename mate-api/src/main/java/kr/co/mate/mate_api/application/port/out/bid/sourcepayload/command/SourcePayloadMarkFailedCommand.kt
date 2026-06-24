package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command

import java.time.OffsetDateTime
import java.util.UUID

/**
 * source payload를 더 이상 자동 재시도하지 않는 FAILED 상태로 남기기 위한 command다.
 */
data class SourcePayloadMarkFailedCommand(
    val sourcePayloadId: Long,
    val processingToken: UUID,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

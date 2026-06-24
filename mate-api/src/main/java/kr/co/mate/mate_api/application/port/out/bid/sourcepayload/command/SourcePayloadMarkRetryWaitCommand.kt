package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command

import java.time.OffsetDateTime
import java.util.UUID

/**
 * 일시적 시스템 오류가 난 source payload를 재시도 대기 상태로 돌리기 위한 command다.
 */
data class SourcePayloadMarkRetryWaitCommand(
    val sourcePayloadId: Long,
    val processingToken: UUID,
    val errorMessage: String,
    val nextRetryAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

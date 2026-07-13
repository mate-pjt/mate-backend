package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import java.time.OffsetDateTime
import java.util.UUID

/**
 * 일시적 시스템 오류가 난 Job을 재시도 대기 상태로 변경할 때 사용하는 값이다.
 */
data class NaraSourcePayloadJobMarkRetryWaitCommand(
    val jobId: Long,
    val processingToken: UUID,
    val errorMessage: String,
    val nextRetryAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import java.time.OffsetDateTime
import java.util.UUID

/**
 * 현재 작업권을 가진 Job을 자동 재시도하지 않는 실패 상태로 확정할 때 사용하는 값이다.
 */
data class NaraSourcePayloadJobMarkFailedCommand(
    val jobId: Long,
    val processingToken: UUID,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)

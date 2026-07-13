package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import java.time.OffsetDateTime
import java.util.UUID

/**
 * 나라장터 원문 처리 Job의 작업권을 원자적으로 선점할 때 DB에 전달하는 값이다.
 */
data class NaraSourcePayloadJobClaimCommand(
    val jobId: Long,
    val processingToken: UUID,
    val claimedAt: OffsetDateTime,
    val staleStartedBefore: OffsetDateTime,
    val maxProcessingAttempts: Int,
)

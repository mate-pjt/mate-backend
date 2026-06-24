package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command

import java.time.OffsetDateTime
import java.util.UUID

/**
 * source payload 정규화 작업을 선점하기 위한 repository 입력값이다.
 *
 * 여러 서버나 recovery scheduler가 동시에 같은 payload를 집어도 DB의 단일 UPDATE 조건으로 한 worker만 성공하게 한다.
 */
data class SourcePayloadClaimCommand(
    val sourcePayloadId: Long,
    val processingToken: UUID,
    val claimedAt: OffsetDateTime,
    val staleStartedBefore: OffsetDateTime,
)

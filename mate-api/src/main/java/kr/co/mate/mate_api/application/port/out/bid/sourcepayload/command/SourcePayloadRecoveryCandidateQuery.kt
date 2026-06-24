package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command

import java.time.OffsetDateTime

/**
 * recovery scheduler가 다시 제출할 source payload 후보 조회 조건이다.
 *
 * 후보 조회는 대상을 찾는 역할만 하고, 실제 중복 처리 방지는 processing claim 단계에서 수행한다.
 */
data class SourcePayloadRecoveryCandidateQuery(
    val now: OffsetDateTime,
    val staleStartedBefore: OffsetDateTime,
    val limit: Int,
)

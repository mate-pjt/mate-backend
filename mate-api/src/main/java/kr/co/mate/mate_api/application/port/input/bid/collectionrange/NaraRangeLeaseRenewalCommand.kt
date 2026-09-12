package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import java.util.UUID

/**
 * 최초 처리권 identity와 한 개의 논리 갱신을 대조한다. 소비자는 한 시도에서 한 개의 갱신만 진행한다.
 * renewalKey는 고정 namespace UUIDv5(attemptId+generation+renewalSequence)로 재구성할 수 있는 비밀이 아닌 값이다.
 * 재시작 후 권위 있는 last/next sequence를 확인하기 전 임의 key나 순서를 추정하지 않는다.
 */
data class NaraRangeLeaseRenewalCommand(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
    val dagRunId: String,
    val claimKey: UUID,
    val generation: Long,
    val renewalSequence: Long,
    val renewalKey: UUID,
)

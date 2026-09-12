package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import java.time.Instant
import java.util.UUID

/** 마지막 수락 응답과 현재 상태를 분리한다. replay가 true여도 현재 작업 권한이 유효하다는 뜻은 아니다. */
data class NaraRangeLeaseRenewalResult(
    val attemptId: Long,
    val generation: Long,
    val renewalSequence: Long,
    val renewalKey: UUID,
    val grantedAt: Instant,
    val grantedLeaseExpiresAt: Instant,
    val replay: Boolean,
    val currentLeaseExpiresAt: Instant,
    val currentValidity: NaraRangeLeaseCurrentValidity,
    val asOf: Instant,
)

package kr.co.mate.mate_api.domain.bid.collectionrange

import java.time.Instant

/** 잠금 뒤 읽은 현재 연결·예약·시각만으로 신규 저장 자격을 판정한다. 저장이나 예외 변환은 하지 않는다. */
object NaraRangeWriteFencePolicy {
    /**
     * 같은 최초 owner이고 현재 시도·예약·시간이 모두 유효할 때만 새 쓰기를 허용한다.
     * @param binding 잠금 아래 읽은 불변 시도와 현재 lease다.
     * @param target 같은 잠금 범위의 현재 대상이다.
     * @param owner 실제 작업자가 취득한 최초 owner다. 누락을 legacy로 해석하지 않는다.
     * @param reset claim 이후 겹치는 성공/관리자 재개가 있으면 true다.
     * @param operationPending 목록 operation이 아직 종료되지 않았을 때 true다.
     * @param now 모든 관련 잠금 대기 뒤 읽은 서버 시각이다.
     * @return null만 허용이며 나머지는 새 쓰기를 하지 않는 구체 사유다. 만료 경계 자체부터 무효다.
     */
    fun rejection(
        binding: NaraRangeAttemptBinding,
        target: NaraRangeAttemptTargetState,
        owner: NaraRangeWriteOwnership?,
        reset: Boolean,
        operationPending: Boolean,
        now: Instant,
    ): NaraRangeWriteRejection? {
        val claim = binding.claim ?: return NaraRangeWriteRejection.IDENTITY
        val lease = binding.leaseRenewal ?: return NaraRangeWriteRejection.IDENTITY
        if (owner != NaraRangeWriteOwnership(binding.attemptId, claim.runId, claim.claimKey, claim.generation) ||
            binding.targetIdentity != target.identity
        ) {
            return NaraRangeWriteRejection.IDENTITY
        }
        if (binding.status != NaraRangeAttemptStatus.CLAIMED ||
            target.currentAttemptId != binding.attemptId ||
            target.status != NaraRangeTargetStatus.RUNNING ||
            !target.requestActive ||
            !target.allGroupsHeld ||
            !operationPending
        ) {
            return NaraRangeWriteRejection.INACTIVE
        }
        return when {
            reset -> NaraRangeWriteRejection.RESET
            now < claim.claimedAt -> NaraRangeWriteRejection.NOT_STARTED
            now >= claim.processingDeadlineAt -> NaraRangeWriteRejection.HARD_DEADLINE
            now >= lease.currentLeaseExpiresAt -> NaraRangeWriteRejection.LEASE_EXPIRED
            else -> null
        }
    }
}

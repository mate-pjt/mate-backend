package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeClaimBindingResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressLeaseResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressValidity
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAcceptedPageProgressPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** outer RC에 합류하지 않는 독립 RR로 읽으며 어떤 처리권이나 상태도 갱신하지 않는다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
class NaraRangeAttemptProgressService(
    private val attempts: NaraRangeAttemptPort,
    private val pages: NaraRangeAcceptedPageProgressPort,
    private val clock: Clock,
    private val details: NaraRangeDetailReadPort,
) : NaraRangeAttemptProgressUseCase {
    override fun getProgress(query: NaraRangeAttemptProgressQuery): NaraRangeAttemptProgressResult {
        if (query.requestId <= 0 || query.targetId <= 0 || query.attemptId <= 0) fail(NaraRangeCollectionErrorCode.INVALID_INPUT)
        // 세 ID를 모두 읽고 대조한다. 현재 포인터가 다른 것은 이력 부재가 아니라 현재 비활성이다.
        val target = attempts.findTarget(query.targetId) ?: fail(NaraRangeCollectionErrorCode.NOT_FOUND)
        val binding = attempts.findAttempt(query.attemptId) ?: fail(NaraRangeCollectionErrorCode.NOT_FOUND)
        if (binding.targetId != query.targetId ||
            binding.targetIdentity.requestId != query.requestId ||
            target.identity.requestId != query.requestId
        ) {
            fail(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
        if (binding.targetIdentity != target.identity) fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        val claim = binding.claim
        val state = binding.leaseRenewal
        if ((claim == null) != (state == null)) fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        val isCurrent = target.currentAttemptId == binding.attemptId
        val active = isCurrent && target.requestActive && target.allGroupsHeld && target.status == NaraRangeTargetStatus.RUNNING
        // 원래 run/계획과 접수 현황의 연결까지 같은 snapshot에서 검산한다. 본문·배열을 다시 파싱하지 않는다.
        val snapshot = claim?.let { pages.read(it.runId) }
        if (snapshot != null && (snapshot.runId != claim!!.runId || snapshot.coveragePlan != binding.targetIdentity.coveragePlan)) {
            fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        val reset = claim != null && attempts.hasResetAfterClaim(binding)
        val operationStates = claim?.let { details.operations(it.runId) }
        val expected =
            binding.targetIdentity.collectionProfile.expectedOperations(
                binding.targetIdentity.coveragePlan.expectedGroups
                    .map { it.sourceOperation.bidType }
                    .toSet(),
            )
        // 실제 저장 상태의 누락을 PENDING으로 추정하지 않고 불변 단계 집합과 대조한다.
        if (operationStates != null &&
            (operationStates.size != expected.size || operationStates.map { it.operation }.toSet() != expected.toSet())
        ) {
            fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        val asOf = clock.instant()
        val validity =
            if (claim == null) {
                NaraRangeProgressValidity.NOT_CLAIMED
            } else {
                progressValidity(NaraRangeLeaseRenewalPolicy.validity(binding, active, reset, asOf))
            }
        return NaraRangeAttemptProgressResult(
            query.requestId,
            query.targetId,
            query.attemptId,
            binding.attemptNumber,
            binding.dagRunId,
            binding.status,
            target.status,
            isCurrent,
            binding.targetIdentity.coveragePlan,
            binding.preparedAt,
            binding.targetIdentity.queueDeadlineAt,
            claim?.runId,
            claim?.let {
                NaraRangeClaimBindingResult(it.claimKey, it.generation, it.claimedAt, it.leaseExpiresAt, it.processingDeadlineAt)
            },
            state?.let {
                NaraRangeProgressLeaseResult(
                    it.currentLeaseExpiresAt,
                    it.sequence,
                    it.lastKey,
                    it.lastRenewedAt,
                    if (it.sequence == Long.MAX_VALUE) null else it.sequence + 1,
                )
            },
            validity,
            asOf,
            snapshot,
            binding.targetIdentity.collectionProfile,
            operationStates?.sortedBy { expected.indexOf(it.operation) },
        )
    }

    /** 준비 전용 상태를 추가하되 기존 갱신 enum의 의미나 직렬화 계약은 바꾸지 않는다. */
    private fun progressValidity(value: NaraRangeLeaseCurrentValidity): NaraRangeProgressValidity =
        when (value) {
            NaraRangeLeaseCurrentValidity.VALID -> NaraRangeProgressValidity.VALID
            NaraRangeLeaseCurrentValidity.LEASE_EXPIRED -> NaraRangeProgressValidity.LEASE_EXPIRED
            NaraRangeLeaseCurrentValidity.HARD_DEADLINE -> NaraRangeProgressValidity.HARD_DEADLINE
            NaraRangeLeaseCurrentValidity.RESET -> NaraRangeProgressValidity.RESET
            NaraRangeLeaseCurrentValidity.INACTIVE -> NaraRangeProgressValidity.INACTIVE
        }

    private fun fail(code: NaraRangeCollectionErrorCode): Nothing = throw MateException(code)
}

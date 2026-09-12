package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptTerminalPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptPrepareSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeNextAttemptSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailurePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationalClosureReason
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 잠금으로 보호된 현재 대상·시도다. 이 객체만으로 transaction 밖 쓰기를 허용하지 않는다. */
data class NaraRangeRecoveryLockedTarget(
    val target: NaraRangeAttemptTargetState,
    val binding: NaraRangeAttemptBinding?,
)

/** 외부 호출 없이 만료 정리와 다음 시도 준비를 원자 수행한다. 서버 종료는 worker 권한 만료 뒤에도 가능하지만 원천 실패를 만들지 않는다. */
@Service
class NaraRangeRecoveryTransactions(
    private val attempts: NaraRangeAttemptPort,
    private val reservations: NaraRangeReservationPort,
    private val recovery: NaraRangeRecoveryPort,
    private val terminals: NaraRangeAttemptTerminalPort,
    private val links: NaraRangeWriteLinkagePort,
    private val operations: NaraCollectionRunOperationAcceptancePort,
    private val coverage: NaraCollectionCoveragePort,
    private val publication: NaraCollectionRunOperationPublicationCoordinator,
    private val properties: NaraRangeCollectionProperties,
    private val clock: Clock,
) {
    /**
     * 활성화된 스케줄러의 bounded 후보를 읽는다. 조회는 실행 권한을 발급하지 않는다.
     * @param expiry 만료 정리 후보를 먼저 읽을 때 true다.
     * @return 최대 설정 batch의 실제 대상 ID다.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    fun candidates(expiry: Boolean): List<Long> =
        if (!enabled()) {
            emptyList()
        } else {
            if (expiry) {
                recovery.expiryCandidates(clock.instant(), properties.recoveryBatchSize)
            } else {
                recovery.dueCandidates(clock.instant(), properties.recoveryBatchSize)
            }
        }

    /**
     * 운영 만료를 먼저 닫고, 실행 준비 대상이면 최초/다음 시도를 한 번 저장한다.
     * @param targetId 후보에서 읽은 대상이며 모든 사실을 잠금 뒤 다시 확인한다.
     * @param expiryOnly true이면 새 시도를 만들지 않는다.
     * @return 이번 호출에서 운영 종료를 새로 저장했으면 true다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    fun advance(
        targetId: Long,
        expiryOnly: Boolean,
    ): Boolean {
        if (!enabled()) return false
        val locked = lock(targetId) ?: return false
        val target = locked.target
        if (!active(target)) return false
        val now = clock.instant()
        val reason = expiryReason(locked, now)
        if (reason != null) {
            close(locked, reason)
            return true
        }
        if (expiryOnly || target.status == NaraRangeTargetStatus.RUNNING) return false
        val binding = locked.binding
        // 이전 실제 실패 영수증과 현재 전체 구간 정책을 모두 대조한 뒤에만 새 논리 시도를 만든다.
        if (target.status == NaraRangeTargetStatus.RETRY_WAIT) {
            val old = binding ?: invalid()
            val receipt = terminals.findReceipt(old.attemptId) ?: invalid()
            if (receipt.targetStatus != NaraRangeTargetStatus.RETRY_WAIT || receipt.ownership.runId != old.claim?.runId) invalid()
            val plan = old.targetIdentity.coveragePlan
            val events = terminals.policyHistory(plan)
            val segments =
                plan.expectedGroups.flatMap {
                    when (
                        val decision =
                            NaraRangeFailurePolicy.evaluate(
                                it,
                                NaraCoverageInterval(plan.windowStart, plan.windowEndExclusive),
                                events,
                                now,
                            )
                    ) {
                        is NaraRangeFailureDecision.Evaluated -> decision.segments
                        is NaraRangeFailureDecision.Rejected -> invalid()
                    }
                }
            if (segments.any { it.status == NaraRangeFailureStatus.NEEDS_REVIEW }) {
                close(locked, NaraRangeOperationalClosureReason.POLICY_REVIEW)
                return true
            }
            if (segments.any { it.status == NaraRangeFailureStatus.BACKOFF }) return false
            val preparedAt = clock.instant()
            if (preparedAt >=
                target.identity.queueDeadlineAt
            ) {
                close(locked, NaraRangeOperationalClosureReason.QUEUE_EXPIRED)
                return true
            }
            val id = attempts.insertNextPrepared(NaraRangeNextAttemptSaveCommand(old, preparedAt))
            recovery.ensureDispatch(attempts.lockAttempt(id, targetId) ?: invalid(), clock.instant())
        } else if (target.status == NaraRangeTargetStatus.QUEUED) {
            val prepared =
                binding ?: attempts.lockAttempt(attempts.insertPrepared(NaraRangeAttemptPrepareSaveCommand(target.identity, now)), targetId)
                    ?: invalid()
            recovery.ensureDispatch(prepared, clock.instant())
        }
        return false
    }

    /**
     * 비잠금 identity로 그룹을 선택하고 정렬 group→target/attempt 순서로 현재 값을 대조한다.
     * @param targetId 실제 대상 ID다.
     * @return 삭제된 대상이면 null이며 저장 연결이 달라지면 NRC010으로 rollback한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lock(targetId: Long): NaraRangeRecoveryLockedTarget? {
        val before = attempts.findTarget(targetId) ?: return null
        reservations.lockGroups(before.identity.coveragePlan.expectedGroups)
        val target = attempts.lockTarget(targetId) ?: invalid()
        if (before.identity != target.identity) invalid()
        val binding = target.currentAttemptId?.let { attempts.lockAttempt(it, targetId) ?: invalid() }
        if (binding != null && binding.targetIdentity != target.identity) invalid()
        return NaraRangeRecoveryLockedTarget(target, binding)
    }

    /**
     * 이미 잠근 활성 대상의 실제 운영 종료만 저장한다. 완료 receipt가 먼저 확정한 상태는 호출자가 제외한다.
     * @param locked 같은 RC의 group→target/attempt 잠금 결과다.
     * @param reason 현재 서버가 확인한 운영 종료 사유이며 source 실패가 아니다.
     * @throws MateException 실행 연결/계획/상태가 바뀌면 NRC010으로 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun close(
        locked: NaraRangeRecoveryLockedTarget,
        reason: NaraRangeOperationalClosureReason,
    ) {
        if (!active(locked.target)) return
        val binding = locked.binding
        if (locked.target.status == NaraRangeTargetStatus.RUNNING && binding?.claim != null) {
            val runId = binding.claim.runId
            operations.lockForPayloadIngestion(runId, NaraCollectionRunOperation.BID_NOTICE_LIST)
            val link = links.findRunLink(runId) ?: invalid()
            if (link.attemptId != binding.attemptId ||
                link.targetId != binding.targetId ||
                coverage.findPlan(runId) != binding.targetIdentity.coveragePlan
            ) {
                invalid()
            }
            if (link.listStatus !in setOf(NaraCollectionRunOperationStatus.PENDING, NaraCollectionRunOperationStatus.RUNNING)) invalid()
            // run/op 잠금 대기 중 유효 lease가 갱신되었는지 재검산한다. 같은 상위 잠금 아래 변경됐으면 손상이다.
            if (attempts.lockAttempt(binding.attemptId, binding.targetId) != binding) invalid()
            publication.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    runId,
                    NaraCollectionRunOperation.BID_NOTICE_LIST,
                    "RANGE_OPERATIONAL_STOP",
                    "범위 수집의 운영 처리 기한 또는 실행 조건이 종료되었습니다.",
                    clock.instant().atOffset(ZoneOffset.UTC),
                ),
            )
        }
        // publication의 실제 부분 인증은 보존하되 실패 정책 사건/worker 영수증을 합성하지 않는다.
        val current = attempts.lockTarget(locked.target.identity.targetId) ?: invalid()
        if (current != locked.target || (binding != null && attempts.lockAttempt(binding.attemptId, binding.targetId) != binding)) invalid()
        recovery.closeOperationally(current, reason, clock.instant())
    }

    /** 현재 활성 상태와 예약만 확인한다. 원래 request ACCEPTED는 전체 성공을 뜻하지 않는다. */
    private fun active(target: NaraRangeAttemptTargetState): Boolean =
        target.requestActive &&
            target.allGroupsHeld &&
            target.status in setOf(NaraRangeTargetStatus.QUEUED, NaraRangeTargetStatus.RUNNING, NaraRangeTargetStatus.RETRY_WAIT)

    /** RUNNING 이후에는 queue 대기 마감 대신 claim의 현재 lease/고정 처리 마감을 적용한다. */
    private fun expiryReason(
        locked: NaraRangeRecoveryLockedTarget,
        now: Instant,
    ): NaraRangeOperationalClosureReason? {
        val binding = locked.binding
        if (locked.target.status != NaraRangeTargetStatus.RUNNING &&
            now >= locked.target.identity.queueDeadlineAt
        ) {
            return NaraRangeOperationalClosureReason.QUEUE_EXPIRED
        }
        if (locked.target.status == NaraRangeTargetStatus.RUNNING) {
            val claim = binding?.claim ?: invalid()
            if (now >= claim.processingDeadlineAt) return NaraRangeOperationalClosureReason.HARD_DEADLINE
            if (now >= (binding.leaseRenewal?.currentLeaseExpiresAt ?: invalid())) return NaraRangeOperationalClosureReason.LEASE_EXPIRED
            if (attempts.hasResetAfterClaim(binding)) return NaraRangeOperationalClosureReason.RESET
        }
        if (binding?.claim == null &&
            binding != null &&
            recovery.findDispatch(binding.attemptId)?.let { NaraRangeDispatchPolicy.exhausted(it, now) } == true
        ) {
            return NaraRangeOperationalClosureReason.DISPATCH_EXHAUSTED
        }
        return null
    }

    private fun enabled() = properties.enabled && properties.dispatchEnabled

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}

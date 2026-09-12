package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRecoveryPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationalClosureReason
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/** HTTP 실행권 예약과 응답 반영만 별도 짧은 RC에서 수행한다. 요청 중 DB 잠금은 유지하지 않는다. */
@Service
class NaraRangeDispatchTransactions(
    private val locks: NaraRangeRecoveryTransactions,
    private val recovery: NaraRangeRecoveryPort,
    private val properties: NaraRangeCollectionProperties,
    private val clock: Clock,
) {
    /**
     * 현재 시도의 다음 HTTP 횟수와 token을 호출 전에 저장한다.
     * @param targetId 서버 후보의 실제 대상이다.
     * @return 활성/준비/시간 조건을 만족하지 않으면 null이며 새 실행을 제출하지 않는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    fun reserve(targetId: Long): NaraRangeDispatchWork? {
        if (!properties.enabled || !properties.dispatchEnabled) return null
        // 대기 중 대상이나 처리권이 바뀔 수 있으므로 상위 잠금 뒤 현재 상태와 서버 시각을 사용한다.
        val locked = locks.lock(targetId) ?: return null
        val binding = locked.binding ?: return null
        if (locked.target.status != NaraRangeTargetStatus.QUEUED ||
            !locked.target.allGroupsHeld ||
            !locked.target.requestActive ||
            binding.claim != null
        ) {
            return null
        }
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        val record = recovery.findDispatch(binding.attemptId) ?: return null
        if (now >= binding.targetIdentity.queueDeadlineAt || NaraRangeDispatchPolicy.exhausted(record, now)) {
            locks.close(
                locked,
                if (now >=
                    binding.targetIdentity.queueDeadlineAt
                ) {
                    NaraRangeOperationalClosureReason.QUEUE_EXPIRED
                } else {
                    NaraRangeOperationalClosureReason.DISPATCH_EXHAUSTED
                },
            )
            return null
        }
        val action = NaraRangeDispatchPolicy.nextAction(record, now) ?: return null
        val deadline =
            record.submissionDeadlineAt
                ?: minOf(binding.targetIdentity.queueDeadlineAt, now.plusSeconds(NaraRangeDispatchPolicy.SUBMISSION_SECONDS))
        val tokenEnd = minOf(deadline, now.plusSeconds(NaraRangeDispatchPolicy.TOKEN_SECONDS))
        val token = UUID.randomUUID()
        // 외부 응답이 유실돼도 호출 횟수가 사라지지 않도록 네트워크로 넘기기 전에 예약한다.
        recovery.saveDispatch(
            record,
            record.copy(
                postCount = record.postCount + if (action == NaraRangeDispatchAction.POST) 1 else 0,
                getCount = record.getCount + if (action == NaraRangeDispatchAction.GET) 1 else 0,
                submissionDeadlineAt = deadline,
                token = token,
                tokenExpiresAt = tokenEnd,
                action = action,
                nextActionAt = tokenEnd,
            ),
        )
        return NaraRangeDispatchWork(
            binding.targetIdentity.requestId,
            targetId,
            binding.attemptId,
            binding.dagRunId,
            token,
            action,
            tokenEnd,
        )
    }

    /**
     * 동일한 현재 실행권의 HTTP 결과만 저장한다. early claim/terminal과 기한 뒤 응답은 덮어쓰지 않는다.
     * @param work 실제 호출 전에 저장한 실행권이다.
     * @param outcome body/identity까지 확인한 단일 HTTP 결과다.
     * @return 동일 token의 결과를 반영했을 때 true, 이미 바뀌거나 만료된 결과는 false다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    fun finish(
        work: NaraRangeDispatchWork,
        outcome: NaraRangeDispatchOutcome,
    ): Boolean {
        val locked = locks.lock(work.targetId) ?: return false
        val binding = locked.binding ?: return false
        // DAG가 응답보다 먼저 claim하거나 끝났다면 제출 결과로 그 실제 상태를 되돌리지 않는다.
        if (binding.attemptId != work.attemptId ||
            binding.targetIdentity.requestId != work.requestId ||
            binding.dagRunId != work.dagRunId
        ) {
            return false
        }
        if (binding.claim != null || locked.target.status != NaraRangeTargetStatus.QUEUED || !locked.target.allGroupsHeld) return false
        val record = recovery.findDispatch(work.attemptId) ?: return false
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        if (record.token != work.token || record.action != work.action || now >= work.tokenExpiresAt) return false
        if (outcome ==
            NaraRangeDispatchOutcome.REJECTED
        ) {
            locks.close(locked, NaraRangeOperationalClosureReason.DISPATCH_REJECTED)
            return true
        }
        val state =
            when {
                outcome == NaraRangeDispatchOutcome.MATCHED -> NaraRangeDispatchState.CONFIRMED
                outcome == NaraRangeDispatchOutcome.NOT_FOUND && work.action == NaraRangeDispatchAction.GET -> NaraRangeDispatchState.READY
                else -> NaraRangeDispatchState.RECONCILING
            }
        recovery.saveDispatch(
            record,
            record.copy(
                state = state,
                token = null,
                tokenExpiresAt = null,
                action = null,
                nextActionAt = now.plusSeconds(NaraRangeDispatchPolicy.RECONCILE_SECONDS),
            ),
        )
        return true
    }
}

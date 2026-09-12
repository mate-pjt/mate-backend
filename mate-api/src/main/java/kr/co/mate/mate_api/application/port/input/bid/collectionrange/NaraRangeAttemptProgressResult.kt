package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import java.time.Instant
import java.util.UUID

/** 현재 조회 상태이며 실제 저장 권한이 아니다. PREPARED는 현재 포인터와 무관하게 NOT_CLAIMED가 우선하며 처리권이 없음을 뜻한다. */
enum class NaraRangeProgressValidity { NOT_CLAIMED, VALID, LEASE_EXPIRED, HARD_DEADLINE, RESET, INACTIVE }

/**
 * 불변 연결과 읽기 시점의 접수 현황이다. PREPARED의 run/claim/lease/snapshot은 모두 null이다.
 * asOf는 같은 조회의 시간 판정 기준이며 현재 상태를 과거 특정 시점으로 복원하는 기능은 아니다.
 */
data class NaraRangeAttemptProgressResult(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
    val attemptNumber: Int,
    val dagRunId: String,
    val attemptStatus: NaraRangeAttemptStatus,
    val targetStatus: NaraRangeTargetStatus,
    val isCurrentAttempt: Boolean,
    val coveragePlan: NaraCollectionCoveragePlan,
    val preparedAt: Instant,
    val queueDeadlineAt: Instant,
    val runId: Long?,
    val claim: NaraRangeClaimBindingResult?,
    val lease: NaraRangeProgressLeaseResult?,
    val currentValidity: NaraRangeProgressValidity,
    val asOf: Instant,
    val acceptedPageSnapshot: NaraRangeAcceptedPageSnapshot?,
    val collectionProfile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY,
    val operationStates: List<NaraRangeOperationState>? = null,
)

/** 마지막 응답 복원과 다음 입력 검산용 상태다. next 값은 새 갱신을 발급하거나 현재 유효성을 보장하지 않는다. */
data class NaraRangeProgressLeaseResult(
    val currentLeaseExpiresAt: Instant,
    val lastRenewalSequence: Long,
    val lastRenewalKey: UUID?,
    val lastRenewedAt: Instant?,
    val nextRenewalSequence: Long?,
)

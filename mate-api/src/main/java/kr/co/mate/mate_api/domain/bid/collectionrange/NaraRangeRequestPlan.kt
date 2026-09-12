package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import java.time.Instant

/** MISSING_ONLY는 실제 인증 구간을 제외하고 FORCE도 예약·실패 제한은 지킨다. */
enum class NaraRangeRequestMode { MISSING_ONLY, FORCE }

/** ACCEPTED는 실행 대상의 접수일 뿐 선택 전체 완료가 아니다. NO_ACTION은 전체 인증으로 실행이 불필요한 경우다. */
enum class NaraRangeRequestStatus { ACCEPTED, NO_ACTION }

/** RETRY_WAIT는 같은 접수의 복구 대기다. SUCCEEDED/NEEDS_REVIEW는 종료이지만 후자는 성공이 아니다. */
enum class NaraRangeTargetStatus { QUEUED, RUNNING, SUCCEEDED, RETRY_WAIT, NEEDS_REVIEW }

/** HELD와 NEEDS_REVIEW는 새 접수를 차단하며 RELEASED만 예약을 해제한다. */
enum class NaraRangeReservationStatus { HELD, RELEASED, NEEDS_REVIEW }

/** SELECTED는 원선택, 나머지는 서로 겹치지 않는 접수 판단 결과다. */
enum class NaraRangeIntervalKind { SELECTED, ACCEPTED, EXCLUDED, CONFLICTING }

/** 원천 데이터 누락 여부가 아니라 실행 계획에서 제외·경합한 이유다. */
enum class NaraRangeIntervalReason { ALREADY_VERIFIED, BACKOFF, NEEDS_REVIEW, RESERVED }

/** 원천에 표현 가능한 분 경계의 명시적 선택이다. 생성만으로 입력 유효성을 보장하지 않는다. */
data class NaraRangeSelection(
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val expectedGroups: Set<NaraCollectionCoverageGroup>,
    val collectionProfile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY,
)

/** 원문 없이 인증 식별자와 실제 증명 범위만 계획에 사용한다. */
data class NaraRangePlanningEvidence(
    val evidenceId: String,
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val verifiedAt: Instant,
)

/** 접수 잠금 뒤 읽은 현재 그룹 예약이다. 기한이 지나도 저장된 예약 상태를 임의 해제하지 않는다. */
data class NaraRangePlanningReservation(
    val targetId: Long,
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val status: NaraRangeReservationStatus,
)

/** 계획 판단에 필요한 bounded 저장 자료이며 실행 중인 legacy run 범위를 추정하지 않는다. */
data class NaraRangePlanningSnapshot(
    val evidence: List<NaraRangePlanningEvidence>,
    val events: List<NaraRangePolicyEvent>,
    val reservations: List<NaraRangePlanningReservation>,
)

/** 선택·실행·제외·경합의 실제 그룹 구간이다. null 사유·횟수·시각은 해당 판단에서 사용하지 않는 값이다. */
data class NaraRangePlannedInterval(
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val kind: NaraRangeIntervalKind,
    val reason: NaraRangeIntervalReason? = null,
    val failureCount: Int? = null,
    val nextEligibleAt: Instant? = null,
    val conflictingTargetId: Long? = null,
    val reservationStatus: NaraRangeReservationStatus? = null,
)

/** 같은 실제 일별 window를 공유하는 그룹만 하나의 실행 대상으로 묶는다. */
data class NaraRangePlannedTarget(
    val window: NaraCoverageInterval,
    val expectedGroups: Set<NaraCollectionCoverageGroup>,
)

/** 시간 합계는 그룹별 합산값이며 고유 공고 수나 실제 하루 길이가 아니다. */
data class NaraRangePlanSummary(
    val selectedGroupDurationSeconds: Long,
    val acceptedGroupDurationSeconds: Long,
    val excludedGroupDurationSeconds: Long,
    val conflictingGroupDurationSeconds: Long,
    val selectedIntervalCount: Int,
    val acceptedIntervalCount: Int,
    val excludedIntervalCount: Int,
    val conflictingIntervalCount: Int,
    val targetCount: Int,
    val selectionFullyScheduled: Boolean,
)

/** 접수 당시 계획을 그대로 저장·반환한다. fingerprint는 확인용이지 인증 토큰이 아니다. */
data class NaraRangeRequestPlan(
    val selection: NaraRangeSelection,
    val mode: NaraRangeRequestMode,
    val pageSize: Int,
    val intervals: List<NaraRangePlannedInterval>,
    val targets: List<NaraRangePlannedTarget>,
    val summary: NaraRangePlanSummary,
    val stateFingerprint: String,
    val noAction: Boolean,
)

/** 잘못된 입력·불변 이력·상한 초과는 실행 가능 구간을 일부라도 반환하지 않는다. */
enum class NaraRangePlanningRejection { INVALID_INPUT, INVALID_HISTORY, LIMIT_EXCEEDED }

/** 순수 계획의 성공 또는 전체 거절 결과다. HTTP 오류 변환은 application 경계가 소유한다. */
sealed interface NaraRangePlanningDecision {
    /** 선택을 전부 판정한 결과다. 실행 대상이 비어도 차단과 전체 인증을 구별해야 한다. */
    data class Planned(
        val plan: NaraRangeRequestPlan,
    ) : NaraRangePlanningDecision

    /** 계획 자체를 안전하게 만들 수 없는 이유다. */
    data class Rejected(
        val reason: NaraRangePlanningRejection,
    ) : NaraRangePlanningDecision
}

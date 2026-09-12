package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import java.time.Instant

/** 자동 실행 가능·백오프 대기·명시적 검토 필요 상태다. 전체 실패 이력의 영구 누적 횟수와 구분한다. */
enum class NaraRangeFailureStatus { AVAILABLE, BACKOFF, NEEDS_REVIEW }

/** 순수 정책이 거절한 이유다. transport 오류 코드와 DB 예외 변환은 application 경계가 담당한다. */
enum class NaraRangePolicyRejection {
    INVALID_INPUT,
    EVENT_CONFLICT,
    LIMIT_EXCEEDED,
    TERMINAL_CONFLICT,
    STALE_GENERATION,
    RESET_SINCE_CLAIM,
    LEASE_EXPIRED,
    PROCESSING_DEADLINE_EXCEEDED,
    SUBMISSION_DEADLINE_EXCEEDED,
    SUBMISSION_ATTEMPTS_EXHAUSTED,
    ACTIVE_ATTEMPT_EXISTS,
    ATTEMPT_NOT_ACTIVE,
}

/**
 * 실제 겹침 경계로 자른 연속 실패 상태다. resetSequence는 해당 구간의 마지막 검증 성공/관리자 재개 순서다.
 * nextEligibleAt은 1~3회 실패의 재시도 가능 시각이며 실패가 없거나 NEEDS_REVIEW면 null이다.
 * 실패 이력은 삭제하지 않고 마지막 reset 뒤의 횟수만 계산한다.
 */
data class NaraRangeFailureSegment(
    val interval: NaraCoverageInterval,
    val failureCount: Int,
    val lastFailureAt: Instant?,
    val nextEligibleAt: Instant?,
    val status: NaraRangeFailureStatus,
    val resetSequence: Long,
)

/** 상한이나 불변 이력 충돌은 일부 성공 결과 대신 전체 Rejected로 반환한다. */
sealed interface NaraRangeFailureDecision {
    /** 선택 범위 전체를 겹치지 않는 구간으로 표현한 결과다. */
    data class Evaluated(
        val segments: List<NaraRangeFailureSegment>,
    ) : NaraRangeFailureDecision

    /** 안전하게 판정할 수 없어 전체 조회·접수를 거절해야 한다. */
    data class Rejected(
        val reason: NaraRangePolicyRejection,
    ) : NaraRangeFailureDecision
}

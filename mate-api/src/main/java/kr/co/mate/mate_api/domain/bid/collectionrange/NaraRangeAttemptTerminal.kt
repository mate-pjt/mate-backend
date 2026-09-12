package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import java.time.Instant

/** worker가 종료를 요청하는 방향이다. 성공은 서버의 실제 목록 인증이 있어야 확정된다. */
enum class NaraRangeTerminalOutcome { SUCCEEDED, FAILED }

/** 원천 최종 실패는 internal worker 보고, 정규화 실패는 서버 저장 근거와 함께 검산한다. */
enum class NaraRangeFinalFailureKind { SOURCE_RETRIES_EXHAUSTED, NORMALIZATION_FAILED }

/** UNCONFIRMED는 실패 횟수를 올리지 않는 미확인이다. 원문 부재를 원천 실패로 추정하지 않는다. */
enum class NaraRangeTerminalGroupOutcome { VERIFIED, SOURCE_FAILED, NORMALIZATION_FAILED, UNCONFIRMED }

/** 순서와 무관한 그룹별 최종 보고다. 같은 그룹 중복은 입력 경계에서 거절한다. */
data class NaraRangeFinalGroupFailure(
    val group: NaraCollectionCoverageGroup,
    val failureKind: NaraRangeFinalFailureKind,
)

/**
 * 실제 고정 window 전체의 종료 결과다. 부분 구간별 실패 수가 달라질 수 있어 최대값을 명시한다.
 * nextEligibleAt은 전체 범위 재시도에 필요한 최댓값이며 검토 필요 또는 성공이면 null이다.
 */
data class NaraRangeTerminalGroupResult(
    val group: NaraCollectionCoverageGroup,
    val outcome: NaraRangeTerminalGroupOutcome,
    val maxConsecutiveFailureCount: Int,
    val nextEligibleAt: Instant?,
)

/** 원래 처리권과 typed report 및 수락 결과를 한 번 저장한다. 시각은 DB 저장 정밀도로 읽어 반환한다. */
data class NaraRangeAttemptTerminal(
    val requestId: Long,
    val targetId: Long,
    val ownership: NaraRangeWriteOwnership,
    val outcome: NaraRangeTerminalOutcome,
    val failedGroups: List<NaraRangeFinalGroupFailure>,
    val terminalAt: Instant,
    val targetStatus: NaraRangeTargetStatus,
    val groups: List<NaraRangeTerminalGroupResult>,
)

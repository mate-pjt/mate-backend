package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanSummary
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlannedInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import java.time.Instant

/** 서버가 계산한 preview다. expiresAt은 UI 확인 기한이고 권한 토큰의 만료가 아니다. */
data class NaraRangePreviewResult(
    val previewedAt: Instant,
    val expiresAt: Instant,
    val plan: NaraRangeRequestPlan,
)

/** 저장된 접수 당시 선택·계획 요약이다. 원선택 전체의 수집 성공을 의미하지 않는다. */
data class NaraRangeRequestResult(
    val requestId: Long,
    val requestKey: String,
    val status: NaraRangeRequestStatus,
    val acceptedAt: Instant,
    val actor: String,
    val selection: NaraRangeSelection,
    val mode: NaraRangeRequestMode,
    val pageSize: Int,
    val reason: String,
    val forceConfirmed: Boolean,
    val summary: NaraRangePlanSummary,
    /** 전체 target 중 QUEUED/RUNNING/RETRY_WAIT의 현재 수다. 접수 당시 targetCount와 구분한다. */
    val activeTargetCount: Long = if (status == NaraRangeRequestStatus.NO_ACTION) 0 else summary.targetCount.toLong(),
)

/** 실제 실행 대상이다. QUEUED는 미준비 또는 attempt만 준비한 상태이고 RUNNING부터 실제 run에 연결된다. */
data class NaraRangeTargetResult(
    val targetId: Long,
    val window: NaraCoverageInterval,
    val expectedGroups: Set<NaraCollectionCoverageGroup>,
    val status: NaraRangeTargetStatus,
    val queueDeadlineAt: Instant,
    val attemptId: Long? = null,
    val runId: Long? = null,
    /** 실행 생성 전에는 null이며 생성 후에는 실제 등록 작업 전체를 제공한다. */
    val operations: List<NaraRangeOperationObservationResult>? = null,
)

/** 각 목록의 전체 건수와 0기준 페이지를 보존한다. 빈 items는 그 페이지에 행이 없다는 뜻이다. */
data class NaraRangePageResult<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Long get() = totalElements / size + if (totalElements % size == 0L) 0 else 1
}

/** 현재 근거로 재계산하지 않는 접수 계획과 실제 target의 독립 페이지다. */
data class NaraRangeRequestDetailResult(
    val request: NaraRangeRequestResult,
    val targets: NaraRangePageResult<NaraRangeTargetResult>,
    val intervals: NaraRangePageResult<NaraRangePlannedInterval>,
)

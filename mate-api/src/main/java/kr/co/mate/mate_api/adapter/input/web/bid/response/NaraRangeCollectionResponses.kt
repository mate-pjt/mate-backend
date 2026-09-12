package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestDetailResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeTargetResult
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanSummary
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlannedInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import java.time.Instant

/** 원천 목록 업무와 등록·변경 조회 기준이다. */
data class NaraRangeGroupResponse(
    val sourceOperation: String,
    val queryType: String,
)

/** UTC 반개구간과 실제 선택한 그룹을 그대로 돌려준다. */
data class NaraRangeSelectionResponse(
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val expectedGroups: List<NaraRangeGroupResponse>,
)

/** 분류 구간은 각 그룹 안에서 서로 겹치지 않는다. SELECTED는 원선택이므로 판단 분류와 따로 합산한다. */
data class NaraRangeIntervalResponse(
    val group: NaraRangeGroupResponse,
    val start: Instant,
    val endExclusive: Instant,
    val kind: String,
    val reason: String?,
    val failureCount: Int?,
    val nextEligibleAt: Instant?,
    val targetId: String?,
    val reservationStatus: String?,
)

/** 실제 실행할 일별 window다. 아직 예약 또는 run이 생성되었다는 의미가 아니다. */
data class NaraRangeExecutableTargetResponse(
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val expectedGroups: List<NaraRangeGroupResponse>,
)

/** DurationSeconds는 선택 그룹별 시간 합계다. source 응답 건수나 실제 하루 길이가 아니다. */
data class NaraRangeSummaryResponse(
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

/** 입력과 현재 근거를 확인한 미리보기다. fingerprint는 비밀이나 권한 증명이 아니다. */
data class NaraRangePreviewResponse(
    val previewedAt: Instant,
    val expiresAt: Instant,
    val stateFingerprint: String,
    val normalizedSelection: NaraRangeSelectionResponse,
    val mode: String,
    val pageSize: Int,
    val summary: NaraRangeSummaryResponse,
    val selectedIntervals: List<NaraRangeIntervalResponse>,
    val acceptedIntervals: List<NaraRangeIntervalResponse>,
    val executableTargets: List<NaraRangeExecutableTargetResponse>,
    val excludedIntervals: List<NaraRangeIntervalResponse>,
    val conflictingIntervals: List<NaraRangeIntervalResponse>,
    val forceConfirmationRequired: Boolean,
    val noAction: Boolean,
    val operation: String = "BID_NOTICE_LIST",
    val timeZone: String = "Asia/Seoul",
    /** 미리보기는 실행 이력이 아니므로 자동 재조회 권고를 제공하지 않는다. */
    val pollAfterSeconds: Int? = null,
    val collectionProfile: String,
    val expectedOperations: List<String>,
)

/** terminal은 전체 활성 target이 없다는 뜻이며 원선택 전체의 성공을 뜻하지 않는다. ACCEPTED는 접수 사실로 유지된다. */
data class NaraRangeRequestResponse(
    val requestId: String,
    val requestKey: String,
    val status: String,
    val terminal: Boolean,
    val activeTargetCount: Long,
    val acceptedAt: Instant,
    val actor: String,
    val normalizedSelection: NaraRangeSelectionResponse,
    val mode: String,
    val pageSize: Int,
    val reason: String,
    val forceConfirmed: Boolean,
    val summary: NaraRangeSummaryResponse,
    val operation: String = "BID_NOTICE_LIST",
    val timeZone: String = "Asia/Seoul",
    /** 종료되면 null이다. 원천 API 호출 주기가 아닌 접수 이력 재확인 권고 초다. */
    val pollAfterSeconds: Int?,
    val collectionProfile: String,
    val expectedOperations: List<String>,
)

/** ID는 실제 binding만 표시한다. 준비 전 운영 종료인 NEEDS_REVIEW는 attemptId/runId가 모두 null일 수 있다. */
data class NaraRangeTargetResponse(
    val targetId: String,
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val expectedGroups: List<NaraRangeGroupResponse>,
    val status: String,
    val queueDeadlineAt: Instant,
    val terminal: Boolean = false,
    val attemptId: String? = null,
    val runId: Long? = null,
    /** null은 실행 미생성 또는 집계 미제공이다. 빈 배열을 상세 정상 완료로 해석하지 않는다. */
    val operations: List<NaraRangeOperationObservationResponse>? = null,
)

/** items의 페이지와 전체 건수를 함께 제공한다. target/interval 목록은 독립적으로 페이지를 넘긴다. */
data class NaraRangePageResponse<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Long,
)

/** 접수 당시 요청과 구간·target을 현재 근거로 재계산하지 않고 반환한다. */
data class NaraRangeRequestDetailResponse(
    val request: NaraRangeRequestResponse,
    val targets: NaraRangePageResponse<NaraRangeTargetResponse>,
    val intervals: NaraRangePageResponse<NaraRangeIntervalResponse>,
)

/**
 * 전체 판정 계획을 원선택·실행·제외·경합 배열로 나누어 노출한다.
 * @receiver application이 상한을 확인한 완전한 미리보기다.
 * @return 실제 예약 상태로 오해하지 않도록 operation·모드·확인 기한을 가진 응답이다.
 */
fun NaraRangePreviewResult.toResponse(): NaraRangePreviewResponse =
    NaraRangePreviewResponse(
        previewedAt,
        expiresAt,
        plan.stateFingerprint,
        plan.selection.toResponse(),
        plan.mode.name,
        plan.pageSize,
        plan.summary.toResponse(),
        plan.intervals.filter { it.kind == NaraRangeIntervalKind.SELECTED }.map { it.toResponse() },
        plan.intervals.filter { it.kind == NaraRangeIntervalKind.ACCEPTED }.map { it.toResponse() },
        plan.targets.map { NaraRangeExecutableTargetResponse(it.window.start, it.window.endExclusive, it.expectedGroups.toResponses()) },
        plan.intervals.filter { it.kind == NaraRangeIntervalKind.EXCLUDED }.map { it.toResponse() },
        plan.intervals.filter { it.kind == NaraRangeIntervalKind.CONFLICTING }.map { it.toResponse() },
        plan.mode == NaraRangeRequestMode.FORCE,
        plan.noAction,
        collectionProfile = plan.selection.collectionProfile.name,
        expectedOperations =
            plan.selection.collectionProfile
                .expectedOperations(
                    plan.selection.expectedGroups
                        .map { it.sourceOperation.bidType }
                        .toSet(),
                ).map { it.name },
    )

/**
 * 저장한 접수 결과의 식별자를 브라우저에서 정밀도를 잃지 않는 문자열로 노출한다.
 * @receiver 최초 접수 또는 동일 키로 복원한 저장 결과다.
 * @return 접수 의미와 실제 원선택·요약을 가진 응답이다.
 */
fun NaraRangeRequestResult.toResponse(): NaraRangeRequestResponse =
    NaraRangeRequestResponse(
        requestId.toString(),
        requestKey,
        status.name,
        status == NaraRangeRequestStatus.NO_ACTION || activeTargetCount == 0L,
        activeTargetCount,
        acceptedAt,
        actor,
        selection.toResponse(),
        mode.name,
        pageSize,
        reason,
        forceConfirmed,
        summary.toResponse(),
        pollAfterSeconds = if (status == NaraRangeRequestStatus.NO_ACTION || activeTargetCount == 0L) null else 5,
        collectionProfile = selection.collectionProfile.name,
        expectedOperations =
            selection.collectionProfile
                .expectedOperations(selection.expectedGroups.map { it.sourceOperation.bidType }.toSet())
                .map { it.name },
    )

/**
 * target과 접수 구간의 독립 페이지를 HTTP 응답으로 변환한다.
 * @receiver primary DB에서 복원한 접수 상세다.
 * @return 아직 없는 시도나 run을 만들지 않는 상세 응답이다.
 */
fun NaraRangeRequestDetailResult.toResponse(): NaraRangeRequestDetailResponse =
    NaraRangeRequestDetailResponse(request.toResponse(), targets.toResponse { it.toResponse() }, intervals.toResponse { it.toResponse() })

/**
 * 요청 목록의 정렬·페이지 전체 수를 그대로 보존한다.
 * @receiver application의 요청 페이지다.
 * @return 각 requestId를 문자열로 변환한 공통 페이지다.
 */
fun NaraRangePageResult<NaraRangeRequestResult>.toResponse(): NaraRangePageResponse<NaraRangeRequestResponse> =
    toResponse {
        it.toResponse()
    }

private fun NaraRangeSelection.toResponse() = NaraRangeSelectionResponse(windowStart, windowEndExclusive, expectedGroups.toResponses())

private fun NaraCollectionCoverageGroup.toResponse() = NaraRangeGroupResponse(sourceOperation.name, queryType.name)

/** 입력 Set의 순서와 관계없이 같은 업무·조회 기준 순서로 표시한다. */
private fun Set<NaraCollectionCoverageGroup>.toResponses() =
    sortedWith(
        compareBy({
            it.sourceOperation.name
        }, { it.queryType.name }),
    ).map { it.toResponse() }

private fun NaraRangePlannedInterval.toResponse() =
    NaraRangeIntervalResponse(
        group.toResponse(),
        window.start,
        window.endExclusive,
        kind.name,
        reason?.name,
        failureCount,
        nextEligibleAt,
        conflictingTargetId?.toString(),
        reservationStatus?.name,
    )

private fun NaraRangeTargetResult.toResponse() =
    NaraRangeTargetResponse(
        targetId.toString(),
        window.start,
        window.endExclusive,
        expectedGroups.toResponses(),
        status.name,
        queueDeadlineAt,
        terminal = status in setOf(NaraRangeTargetStatus.SUCCEEDED, NaraRangeTargetStatus.NEEDS_REVIEW),
        attemptId = attemptId?.toString(),
        runId = runId,
        operations =
            operations?.map {
                NaraRangeOperationObservationResponse(
                    it.operation.name,
                    it.status.name,
                    it.sourcePayloadCount,
                    it.pendingPayloadCount,
                    it.processedPayloadCount,
                    it.partiallyProcessedPayloadCount,
                    it.failedPayloadCount,
                    it.itemCount,
                    it.failedItemCount,
                )
            },
    )

private fun NaraRangePlanSummary.toResponse() =
    NaraRangeSummaryResponse(
        selectedGroupDurationSeconds,
        acceptedGroupDurationSeconds,
        excludedGroupDurationSeconds,
        conflictingGroupDurationSeconds,
        selectedIntervalCount,
        acceptedIntervalCount,
        excludedIntervalCount,
        conflictingIntervalCount,
        targetCount,
        selectionFullyScheduled,
    )

private fun <T, R> NaraRangePageResult<T>.toResponse(mapper: (T) -> R) =
    NaraRangePageResponse(items.map(mapper), page, size, totalElements, totalPages)

package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageDayResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageGroupQueryResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryContext
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageRangeResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageSummary
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import java.time.Instant
import java.time.LocalDate

/** 날짜의 양 끝을 포함하는 선택이며 expectedGroups는 서버가 실제 조회한 업무·등록/변경 조합이다. */
data class NaraCoverageSelectionResponse(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val expectedGroups: List<NaraCollectionCoveragePlannedGroupResponse>,
)

/** 범위 조회는 일별 요약만 제공한다. asOf는 증거·기간 기준이고 실행 상태는 조회 snapshot 기준이다. 설정은 권한이 아니다. */
data class NaraCoverageRangeResponse(
    val timeZone: String,
    val asOf: Instant,
    val selection: NaraCoverageSelectionResponse,
    val operationalConfigured: Boolean,
    val autoRecoveryConfigured: Boolean,
    val graceSeconds: Long?,
    val days: List<NaraCoverageDateResponse>,
)

/** 목록 근거와 상세 확보는 별도 축이며 UNKNOWN/null을 0건으로 표시하지 않는다. */
data class NaraCoverageDateResponse(
    val date: LocalDate,
    val listCoverage: NaraCoverageSummaryResponse,
    val detailAcquisition: NaraCoverageDetailResponse = NaraCoverageDetailResponse(),
)

/** DurationSeconds는 선택 그룹별 시간 합계다. 실제 24시간이나 고유 공고 수가 아니다. */
data class NaraCoverageSummaryResponse(
    val operation: String,
    val coverageStatus: String,
    val managedDurationSeconds: Long,
    val eligibleDurationSeconds: Long,
    val coveredDurationSeconds: Long,
    val missingDurationSeconds: Long,
    val activeAttemptCount: Int,
)

/** 상세 확보 상태는 목록 조회 증명으로 추정하지 않는다. null은 미확인이지 0건이 아니다. */
data class NaraCoverageDetailResponse(
    val status: String = "UNKNOWN",
    val counts: Map<String, Long>? = null,
)

/** 단일 서울 날짜의 48개 표시 칸이다. asOf는 증거·기간 기준이고 실행 상태는 조회 snapshot 기준이다. 식별자는 실제 행이다. */
data class NaraCoverageDayResponse(
    val timeZone: String,
    val asOf: Instant,
    val selection: NaraCoverageSelectionResponse,
    val operationalConfigured: Boolean,
    val autoRecoveryConfigured: Boolean,
    val graceSeconds: Long?,
    val date: LocalDate,
    val evidence: List<NaraCoverageEvidenceResponse>,
    val slots: List<NaraCoverageSlotResponse>,
)

/** 원문·비밀 키 없이 직접 표시 가능한 증거다. totalCount는 등록/변경 중복이 가능한 응답 행 수다. */
data class NaraCoverageEvidenceResponse(
    val evidenceId: String,
    val runId: Long,
    val sourceOperation: String,
    val queryType: String,
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val verifiedAt: Instant,
    val pageCount: Int,
    val totalCount: Long,
)

/** 칸의 대표 상태는 서버가 결정하며 화면이 그룹 상태로 재추론하지 않는다. */
data class NaraCoverageSlotResponse(
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    val listCoverage: NaraCoverageSlotListResponse,
    val detailAcquisition: NaraCoverageDetailResponse = NaraCoverageDetailResponse(),
)

/** 관리·유예·미래·진행 상태는 검증 근거 충족 상태와 독립적이다. */
data class NaraCoverageSlotListResponse(
    val operation: String,
    val coverageStatus: String,
    val scopeStatus: String,
    val hasGracePeriod: Boolean,
    val hasFuturePeriod: Boolean,
    val activeAttemptCount: Int,
    val groups: List<NaraCoverageGroupQueryResponse>,
)

/** MISSING은 실제 공고 유실이 아닌 검증 근거 부족이다. 모든 구간은 실제 반개구간이다. */
data class NaraCoverageGroupQueryResponse(
    val sourceOperation: String,
    val queryType: String,
    val coverageStatus: String,
    val managedIntervals: List<NaraCoverageIntervalResponse>,
    val eligibleIntervals: List<NaraCoverageIntervalResponse>,
    val coveredIntervals: List<NaraCoverageCoveredResponse>,
    val missingIntervals: List<NaraCoverageIntervalResponse>,
    val graceIntervals: List<NaraCoverageIntervalResponse>,
    val futureIntervals: List<NaraCoverageIntervalResponse>,
    val latestAttempt: NaraCoverageAttemptResponse?,
    val lastSuccess: NaraCoverageSuccessResponse?,
    val activeAttemptCount: Int,
    val unverifiedAttempt: NaraCoverageAttemptResponse?,
)

/** 시작 포함·끝 제외 UTC instant 구간이다. */
data class NaraCoverageIntervalResponse(
    val start: Instant,
    val endExclusive: Instant,
)

/** 이 구간을 증명하는 근거를 day.evidence에서 찾을 수 있다. */
data class NaraCoverageCoveredResponse(
    val start: Instant,
    val endExclusive: Instant,
    val evidenceIds: List<String>,
)

/** 실제 실행의 상태와 시작 순서다. null attempt는 해당 조건으로 알려진 실행이 없다는 뜻이다. */
data class NaraCoverageAttemptResponse(
    val runId: Long,
    val status: String,
    val startedAt: Instant,
    val windowStart: Instant,
    val windowEndExclusive: Instant,
)

/** 최근 확정 한 건이며 coveredIntervals의 합집합 증명을 대신하지 않는다. */
data class NaraCoverageSuccessResponse(
    val evidenceId: String,
    val verifiedAt: Instant,
)

/**
 * application 일별 요약을 별도 HTTP DTO로 옮긴다.
 * @receiver 서버 시각과 실제 선택 대상을 포함한 조회 결과
 * @return 상세 미확인과 자동 복구 비활성을 명시한 날짜별 응답
 */
fun NaraCoverageRangeResult.toResponse(): NaraCoverageRangeResponse =
    NaraCoverageRangeResponse(
        "Asia/Seoul",
        context.asOf,
        context.selection(),
        context.operationalConfigured,
        false,
        context.graceSeconds,
        days.map { NaraCoverageDateResponse(it.date, it.listCoverage.toSummaryResponse()) },
    )

/**
 * 하루의 안전한 근거와 실제 경계를 HTTP 응답으로 옮긴다.
 * @receiver 참조 상한 검증을 마친 application 하루 결과
 * @return 실제 48칸과 참조 대상 인증 목록. 목록이 비면 저장된 인증이 없다는 뜻이다.
 */
fun NaraCoverageDayResult.toResponse(): NaraCoverageDayResponse =
    NaraCoverageDayResponse(
        "Asia/Seoul",
        context.asOf,
        context.selection(),
        context.operationalConfigured,
        false,
        context.graceSeconds,
        date,
        evidence.map {
            NaraCoverageEvidenceResponse(
                it.evidenceId,
                it.runId,
                it.group.sourceOperation.name,
                it.group.queryType.name,
                it.window.start,
                it.window.endExclusive,
                it.verifiedAt,
                it.pageCount,
                it.totalCount,
            )
        },
        slots.map {
            NaraCoverageSlotResponse(
                it.window.start,
                it.window.endExclusive,
                NaraCoverageSlotListResponse(
                    "BID_NOTICE_LIST",
                    it.coverageStatus.name,
                    it.scopeStatus.name,
                    it.hasGracePeriod,
                    it.hasFuturePeriod,
                    it.activeAttemptCount,
                    it.groups.map { group -> group.toGroupResponse() },
                ),
            )
        },
    )

private fun NaraCoverageQueryContext.selection() =
    NaraCoverageSelectionResponse(
        startDate,
        endDate,
        expectedGroups.map { NaraCollectionCoveragePlannedGroupResponse(it.sourceOperation.name, it.queryType.name) },
    )

private fun NaraCoverageSummary.toSummaryResponse() =
    NaraCoverageSummaryResponse(
        "BID_NOTICE_LIST",
        coverageStatus.name,
        managedDurationSeconds,
        eligibleDurationSeconds,
        coveredDurationSeconds,
        missingDurationSeconds,
        activeAttemptCount,
    )

private fun NaraCoverageGroupQueryResult.toGroupResponse() =
    NaraCoverageGroupQueryResponse(
        group.sourceOperation.name,
        group.queryType.name,
        coverageStatus.name,
        managedIntervals.map { it.toIntervalResponse() },
        eligibleIntervals.map { it.toIntervalResponse() },
        coveredIntervals.map { NaraCoverageCoveredResponse(it.interval.start, it.interval.endExclusive, it.evidenceIds) },
        missingIntervals.map { it.toIntervalResponse() },
        graceIntervals.map { it.toIntervalResponse() },
        futureIntervals.map { it.toIntervalResponse() },
        latestAttempt?.toAttemptResponse(),
        lastSuccess?.let { NaraCoverageSuccessResponse(it.evidenceId, it.verifiedAt) },
        activeAttemptCount,
        unverifiedAttempt?.toAttemptResponse(),
    )

private fun NaraCoverageInterval.toIntervalResponse() = NaraCoverageIntervalResponse(start, endExclusive)

private fun NaraCoverageAttemptResult.toAttemptResponse() =
    NaraCoverageAttemptResponse(
        runId,
        status.name,
        startedAt,
        window.start,
        window.endExclusive,
    )

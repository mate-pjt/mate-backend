package kr.co.mate.mate_api.application.port.input.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageQueryStatus
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageScopeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.Instant
import java.time.LocalDate

/**
 * asOf는 증거·기간 계산 기준 시각이다. 실행 상태는 일관된 DB 조회 snapshot의 현재 값이며 과거 상태 복원은 아니다.
 * 운영 설정은 사용자 권한이 아니며 자동 복구는 아직 비활성이다.
 */
data class NaraCoverageQueryContext(
    val asOf: Instant,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val expectedGroups: Set<NaraCollectionCoverageGroup>,
    val operationalConfigured: Boolean,
    val graceSeconds: Long?,
)

/** 날짜별 요약만 담는 범위 조회 결과다. */
data class NaraCoverageRangeResult(
    val context: NaraCoverageQueryContext,
    val days: List<NaraCoverageDateSummary>,
)

/** 하루 요약. DurationSeconds는 선택 그룹별 시간 합계이므로 실제 하루 길이가 아니다. */
data class NaraCoverageDateSummary(
    val date: LocalDate,
    val listCoverage: NaraCoverageSummary,
)

/** 중복 구간을 제거한 그룹별 시간을 합산하며 실행 수는 그룹 중복을 제거한 실제 run 수다. */
data class NaraCoverageSummary(
    val coverageStatus: NaraCoverageQueryStatus,
    val managedDurationSeconds: Long,
    val eligibleDurationSeconds: Long,
    val coveredDurationSeconds: Long,
    val missingDurationSeconds: Long,
    val activeAttemptCount: Int,
)

/** 원문·상세 공고 조회에 의존하지 않는 하루의 안전한 근거 목록과 48개 표시 칸이다. */
data class NaraCoverageDayResult(
    val context: NaraCoverageQueryContext,
    val date: LocalDate,
    val evidence: List<NaraCoverageEvidenceResult>,
    val slots: List<NaraCoverageSlotResult>,
)

/** 각 근거는 실제 실행과 그룹의 불변 인증이다. totalCount는 고유 공고 수가 아닌 원천 응답 행 수다. */
data class NaraCoverageEvidenceResult(
    val evidenceId: String,
    val runId: Long,
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val verifiedAt: Instant,
    val pageCount: Int,
    val totalCount: Long,
)

/** 관리 범위·유예·미래와 목록 근거 충족 상태를 독립적으로 표시한다. */
data class NaraCoverageSlotResult(
    val window: NaraCoverageInterval,
    val coverageStatus: NaraCoverageQueryStatus,
    val scopeStatus: NaraCoverageScopeStatus,
    val hasGracePeriod: Boolean,
    val hasFuturePeriod: Boolean,
    val activeAttemptCount: Int,
    val groups: List<NaraCoverageGroupQueryResult>,
)

/** 실제 경계로 자른 그룹별 구간이다. legacy 실행은 별도 미인증 시도로만 남긴다. */
data class NaraCoverageGroupQueryResult(
    val group: NaraCollectionCoverageGroup,
    val coverageStatus: NaraCoverageQueryStatus,
    val managedIntervals: List<NaraCoverageInterval>,
    val eligibleIntervals: List<NaraCoverageInterval>,
    val coveredIntervals: List<NaraCoverageCoveredResult>,
    val missingIntervals: List<NaraCoverageInterval>,
    val graceIntervals: List<NaraCoverageInterval>,
    val futureIntervals: List<NaraCoverageInterval>,
    val latestAttempt: NaraCoverageAttemptResult?,
    val lastSuccess: NaraCoverageSuccessResult?,
    val activeAttemptCount: Int,
    val unverifiedAttempt: NaraCoverageAttemptResult?,
)

/** 이 구간 전체를 각각 증명하는 day-level 근거 식별자다. 인접 구간은 근거 집합이 같을 때만 합칠 수 있다. */
data class NaraCoverageCoveredResult(
    val interval: NaraCoverageInterval,
    val evidenceIds: List<String>,
)

/** 실제 시작 시각 순서로 선택된 실행이며 늦은 실패가 더 이른 진행 실행 수를 가리지 않는다. */
data class NaraCoverageAttemptResult(
    val runId: Long,
    val status: NaraCollectionRunStatus,
    val startedAt: Instant,
    val window: NaraCoverageInterval,
)

/** 가장 최근 확정 기록일 뿐, 시간 합집합을 혼자 증명하는 대표 근거는 아니다. */
data class NaraCoverageSuccessResult(
    val evidenceId: String,
    val verifiedAt: Instant,
)

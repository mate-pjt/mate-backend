package kr.co.mate.mate_api.application.service.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageCoveredResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageGroupQueryResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryContext
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageSlotResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageSuccessResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageSummary
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryAttempt
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryEvidence
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQuerySnapshot
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageIntervals
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageTimePolicy
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageWindowPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import java.time.Instant

/** 한 DB snapshot을 그룹별로 나눈 뒤 순수 시간 정책으로 표시 결과를 조립한다. DB 조회나 인증 쓰기는 하지 않는다. */
class NaraCoverageQueryProjector(
    private val context: NaraCoverageQueryContext,
    snapshot: NaraCoverageQuerySnapshot,
    private val operationalStart: Instant?,
) {
    private val scopes = snapshot.scopes.groupBy { it.group }

    // 저장된 인증 시각을 도메인 시간 정책으로 확인한 뒤 표시 근거만 선택한다.
    val evidence: List<NaraCoverageQueryEvidence> =
        snapshot.evidence.filter {
            NaraCoverageTimePolicy.isProofUsable(it.interval, it.verifiedAt, context.asOf)
        }
    private val evidenceByGroup = evidence.groupBy { it.group }
    private val attempts = snapshot.attempts.filter { it.startedAt <= context.asOf }.groupBy { it.group }
    private val boundaries = NaraCoverageTimePolicy.boundaries(context.asOf, context.graceSeconds)
    private var referenceCount = 0

    /**
     * 날짜 하나의 그룹별 시간을 중복 제거한 뒤 합산한다. 근거 참조 배열은 만들지 않는다.
     * @param window 서울 하루에 대응하는 반개구간
     * @return 실제 하루 시간이 아닌 선택 그룹별 시간 합계와 distinct 활성 run 수다.
     */
    fun summarize(window: NaraCoverageInterval): NaraCoverageSummary {
        val groups = context.expectedGroups.map { projectGroup(it, window, false) }
        val managed = groups.sumOf { it.managedIntervals.seconds() }
        val eligible = groups.sumOf { it.eligibleIntervals.seconds() }
        val covered = groups.sumOf { it.coveredIntervals.sumOf { covered -> covered.interval.durationSeconds } }
        return NaraCoverageSummary(
            NaraCoverageIntervals.status(eligible, covered),
            managed,
            eligible,
            covered,
            eligible - covered,
            activeRunIds(window).size,
        )
    }

    /**
     * 표시 칸을 실제 관리·근거 경계로 자른다.
     * @param window 서울 날짜 안의 30분 반개구간
     * @return 그룹별 실제 구간과 서버 대표 상태다. scope와 grace/future는 인증 상태와 별개다.
     * @throws MateException 하루의 근거 참조가 30,000개를 초과하면 응답을 만들지 않고 범위 축소 오류를 낸다.
     */
    fun slot(window: NaraCoverageInterval): NaraCoverageSlotResult {
        val groups = context.expectedGroups.map { projectGroup(it, window, true) }
        val eligible = groups.sumOf { it.eligibleIntervals.seconds() }
        val covered = groups.sumOf { it.coveredIntervals.sumOf { covered -> covered.interval.durationSeconds } }
        val managed = groups.sumOf { it.managedIntervals.seconds() }
        val scopeStatus = NaraCoverageIntervals.scopeStatus(managed, window.durationSeconds * context.expectedGroups.size)
        return NaraCoverageSlotResult(
            window,
            NaraCoverageIntervals.status(eligible, covered),
            scopeStatus,
            groups.any { it.graceIntervals.isNotEmpty() },
            groups.any { it.futureIntervals.isNotEmpty() },
            activeRunIds(window).size,
            groups,
        )
    }

    /** 그룹 판정에 실제 실행을 결합한다. includeReferences=false인 날짜 요약은 근거 ID 배열을 만들지 않는다. */
    private fun projectGroup(
        group: NaraCollectionCoverageGroup,
        window: NaraCoverageInterval,
        includeReferences: Boolean,
    ): NaraCoverageGroupQueryResult {
        // 해당 그룹의 실제 인증 범위를 모아 관리·확인 대상·충족·부족 구간을 판정한다.
        val proof = evidenceByGroup[group].orEmpty().filter { NaraCoverageIntervals.intersect(it.interval, window) != null }
        val assessment =
            NaraCoverageWindowPolicy.assess(
                window,
                scopes[group].orEmpty().map { it.interval },
                operationalStart,
                boundaries,
                proof.map { it.interval },
            )
        // 하루 상세만 구간별 증거 참조를 만들고 총량을 검사한다.
        val covered =
            if (includeReferences) {
                coveredReferences(assessment.eligible, proof)
            } else {
                assessment.covered.map { NaraCoverageCoveredResult(it, emptyList()) }
            }
        // 최근 strict 실행과 legacy 미인증 실행을 분리하고 진행 run은 별도로 센다.
        val knownAttempts = attempts[group].orEmpty().filter { NaraCoverageIntervals.intersect(it.interval, window) != null }
        val latest = knownAttempts.filterNot { it.legacy }.maxWithOrNull(attemptOrder)
        val legacy = knownAttempts.filter { it.legacy }.maxWithOrNull(attemptOrder)
        val success = proof.maxWithOrNull(compareBy({ it.verifiedAt }, { it.runId }))
        return NaraCoverageGroupQueryResult(
            group,
            NaraCoverageIntervals.status(assessment.eligible.seconds(), assessment.covered.seconds()),
            assessment.managed,
            assessment.eligible,
            covered,
            assessment.missing,
            assessment.grace,
            assessment.future,
            latest?.toResult(),
            success?.let { NaraCoverageSuccessResult(it.evidenceId, it.verifiedAt) },
            knownAttempts
                .filter { it.status == NaraCollectionRunStatus.RUNNING }
                .map { it.runId }
                .toSet()
                .size,
            legacy?.toResult(),
        )
    }

    /** 경계 이벤트를 순서대로 처리해 각 작은 구간 전체를 증명하는 ID만 참조한다. 참조 복사 전에 총량을 검사한다. */
    private fun coveredReferences(
        eligible: List<NaraCoverageInterval>,
        proof: List<NaraCoverageQueryEvidence>,
    ): List<NaraCoverageCoveredResult> {
        val result = mutableListOf<NaraCoverageCoveredResult>()
        for (target in eligible) {
            val events = sortedMapOf<Instant, MutableList<Pair<String, Boolean>>>()
            for (item in proof) {
                val clipped = NaraCoverageIntervals.intersect(target, item.interval) ?: continue
                events.getOrPut(clipped.start) { mutableListOf() }.add(item.evidenceId to true)
                events.getOrPut(clipped.endExclusive) { mutableListOf() }.add(item.evidenceId to false)
            }
            val active = sortedSetOf<String>()
            var previous: Instant? = null
            for ((at, changes) in events) {
                val start = previous
                if (start != null && start < at && active.isNotEmpty()) {
                    if (active.size >
                        MAX_REFERENCES - referenceCount
                    ) {
                        throw MateException(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED)
                    }
                    referenceCount += active.size
                    result.add(NaraCoverageCoveredResult(NaraCoverageInterval(start, at), active.toList()))
                }
                changes.forEach { (id, added) -> if (added) active.add(id) else active.remove(id) }
                previous = at
            }
        }
        return result
    }

    /** 조회 그룹의 실제 활성 run만 모으고 여러 그룹을 가진 같은 run은 한 번만 센다. */
    private fun activeRunIds(window: NaraCoverageInterval): Set<Long> =
        context.expectedGroups
            .flatMap { group ->
                attempts[group]
                    .orEmpty()
                    .filter {
                        it.status == NaraCollectionRunStatus.RUNNING &&
                            NaraCoverageIntervals.intersect(it.interval, window) != null
                    }.map { it.runId }
            }.toSet()

    private fun List<NaraCoverageInterval>.seconds() = sumOf { it.durationSeconds }

    private fun NaraCoverageQueryAttempt.toResult() = NaraCoverageAttemptResult(runId, status, startedAt, interval)

    companion object {
        private const val MAX_REFERENCES = 30_000
        private val attemptOrder = compareBy<NaraCoverageQueryAttempt>({ it.startedAt }, { it.runId })
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeTargetResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRequestLookupPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRequestQueryPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeStoredRequest
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalReason
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanSummary
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlannedInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeReservationStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraRangeCollectionRequestIntervalsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.NaraRangeCollectionRequestsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ATTEMPTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_REQUEST_INTERVALS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGET_GROUPS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 각 페이지의 그룹은 한 번의 IN 조회로 읽어 요청·target별 N+1을 만들지 않는다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeRequestQueryAdapter(
    private val dsl: DSLContext,
    private val observations: NaraRangeOperationObservationReader,
) : NaraRangeRequestLookupPort,
    NaraRangeRequestQueryPort {
    override fun findByKey(requestKey: String): NaraRangeStoredRequest? {
        val r = NARA_RANGE_COLLECTION_REQUESTS
        return dsl.selectFrom(r).where(r.REQUEST_KEY.eq(requestKey)).fetchOne()?.let { row ->
            NaraRangeStoredRequest(
                toResult(row, selectedGroups(listOf(row.id!!)).getValue(row.id!!), activeTargetCounts(listOf(row.id!!)).getValue(row.id!!)),
                row.bodyFingerprint!!,
            )
        }
    }

    override fun findById(requestId: Long): NaraRangeStoredRequest? {
        val r = NARA_RANGE_COLLECTION_REQUESTS
        return dsl.selectFrom(r).where(r.ID.eq(requestId)).fetchOne()?.let { row ->
            NaraRangeStoredRequest(
                toResult(
                    row,
                    selectedGroups(listOf(requestId)).getValue(requestId),
                    activeTargetCounts(listOf(requestId)).getValue(requestId),
                ),
                row.bodyFingerprint!!,
            )
        }
    }

    override fun list(query: NaraRangePageQuery): NaraRangePageResult<NaraRangeRequestResult> {
        val r = NARA_RANGE_COLLECTION_REQUESTS
        val total = dsl.select(DSL.count().cast(Long::class.java)).from(r).fetchOne(0, Long::class.java)!!
        val rows =
            dsl
                .selectFrom(r)
                .orderBy(r.ACCEPTED_AT.desc(), r.ID.desc())
                .limit(query.size)
                .offset(offset(query))
                .fetch()
        val groups = selectedGroups(rows.map { it.id!! })
        val activeCounts = activeTargetCounts(rows.map { it.id!! })
        return NaraRangePageResult(
            rows.map { toResult(it, groups.getValue(it.id!!), activeCounts.getValue(it.id!!)) },
            query.page,
            query.size,
            total,
        )
    }

    override fun targets(
        requestId: Long,
        query: NaraRangePageQuery,
    ): NaraRangePageResult<NaraRangeTargetResult> {
        val t = NARA_RANGE_COLLECTION_TARGETS
        val total =
            dsl
                .select(DSL.count().cast(Long::class.java))
                .from(t)
                .where(t.REQUEST_ID.eq(requestId))
                .fetchOne(0, Long::class.java)!!
        val rows =
            dsl
                .selectFrom(t)
                .where(t.REQUEST_ID.eq(requestId))
                .orderBy(t.ORDINAL)
                .limit(query.size)
                .offset(offset(query))
                .fetch()
        val g = NARA_RANGE_COLLECTION_TARGET_GROUPS
        val groupRows =
            if (rows.isEmpty()) {
                emptyList()
            } else {
                dsl
                    .select(g.TARGET_ID, g.SOURCE_OPERATION, g.QUERY_TYPE)
                    .from(g)
                    .where(g.TARGET_ID.`in`(rows.map { it.id!! }))
                    .limit(query.size * 6 + 1)
                    .fetch()
            }
        if (groupRows.size > query.size * 6) throw MateException(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        val groups = groupRows.groupBy({ it[g.TARGET_ID]!! }, { group(it[g.SOURCE_OPERATION]!!, it[g.QUERY_TYPE]!!) })
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        val attemptIds = rows.mapNotNull { it.currentAttemptId }
        val attempts =
            if (attemptIds.isEmpty()) {
                emptyMap()
            } else {
                dsl
                    .select(a.ID, a.TARGET_ID, a.STATUS, a.COLLECTION_RUN_ID)
                    .from(a)
                    .where(a.ID.`in`(attemptIds))
                    .limit(query.size + 1)
                    .fetch()
                    .associateBy { it[a.ID]!! }
            }
        if (attempts.keys != attemptIds.toSet()) throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        val operations = observations.read(attempts.values.mapNotNull { it[a.COLLECTION_RUN_ID] }.toSet())
        return NaraRangePageResult(
            rows.map {
                val status =
                    try {
                        NaraRangeTargetStatus.valueOf(it.status!!)
                    } catch (_: IllegalArgumentException) {
                        throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
                    }
                val attempt = it.currentAttemptId?.let(attempts::getValue)
                // 현재 target 상태와 실제 binding을 함께 대조해 존재하는 시도/run을 null로 숨기지 않는다.
                val intact =
                    when (status) {
                        NaraRangeTargetStatus.QUEUED ->
                            attempt == null ||
                                (attempt[a.STATUS] == "PREPARED" && attempt[a.COLLECTION_RUN_ID] == null)
                        NaraRangeTargetStatus.RUNNING,
                        NaraRangeTargetStatus.SUCCEEDED,
                        NaraRangeTargetStatus.RETRY_WAIT,
                        ->
                            attempt != null &&
                                attempt[a.STATUS] == "CLAIMED" &&
                                attempt[a.COLLECTION_RUN_ID] != null
                        NaraRangeTargetStatus.NEEDS_REVIEW ->
                            attempt == null ||
                                (attempt[a.STATUS] == "PREPARED" && attempt[a.COLLECTION_RUN_ID] == null) ||
                                (attempt[a.STATUS] == "CLAIMED" && attempt[a.COLLECTION_RUN_ID] != null)
                    }
                if (!intact || (attempt != null && attempt[a.TARGET_ID] != it.id)) {
                    throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
                }
                NaraRangeTargetResult(
                    it.id!!,
                    NaraCoverageInterval(it.windowStart!!.toInstant(), it.windowEndExclusive!!.toInstant()),
                    groups[it.id!!]?.toSet()?.takeIf { it.isNotEmpty() }
                        ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY),
                    status,
                    it.queueDeadlineAt!!.toInstant(),
                    it.currentAttemptId,
                    attempt?.get(a.COLLECTION_RUN_ID),
                    attempt?.get(a.COLLECTION_RUN_ID)?.let(operations::getValue),
                )
            },
            query.page,
            query.size,
            total,
        )
    }

    override fun intervals(
        requestId: Long,
        query: NaraRangePageQuery,
    ): NaraRangePageResult<NaraRangePlannedInterval> {
        val i = NARA_RANGE_COLLECTION_REQUEST_INTERVALS
        val total =
            dsl
                .select(DSL.count().cast(Long::class.java))
                .from(i)
                .where(i.REQUEST_ID.eq(requestId))
                .fetchOne(0, Long::class.java)!!
        val rows =
            dsl
                .selectFrom(i)
                .where(i.REQUEST_ID.eq(requestId))
                .orderBy(i.ORDINAL)
                .limit(query.size)
                .offset(offset(query))
                .fetch()
        return NaraRangePageResult(rows.map(::toInterval), query.page, query.size, total)
    }

    /** 원선택의 그룹만 별도 분류에서 복원한다. 실행된 그룹만 읽어 일부 접수를 전체 선택으로 축소하지 않는다. */
    private fun selectedGroups(requestIds: List<Long>): Map<Long, Set<NaraCollectionCoverageGroup>> {
        if (requestIds.isEmpty()) return emptyMap()
        val i = NARA_RANGE_COLLECTION_REQUEST_INTERVALS
        val rows =
            dsl
                .select(i.REQUEST_ID, i.SOURCE_OPERATION, i.QUERY_TYPE)
                .from(i)
                .where(i.REQUEST_ID.`in`(requestIds))
                .and(i.KIND.eq("SELECTED"))
                .limit(requestIds.size * 6 + 1)
                .fetch()
        if (rows.size > requestIds.size * 6) throw MateException(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        val groups =
            rows
                .groupBy(
                    { it[i.REQUEST_ID]!! },
                    { group(it[i.SOURCE_OPERATION]!!, it[i.QUERY_TYPE]!!) },
                ).mapValues { it.value.toSet() }
        if (groups.keys != requestIds.toSet() ||
            groups.values.any { it.isEmpty() }
        ) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        return groups
    }

    /** target 페이지와 무관하게 각 요청 전체의 현재 활성 수를 한 번에 집계한다. 종료를 성공으로 바꾸지 않는다. */
    private fun activeTargetCounts(requestIds: List<Long>): Map<Long, Long> {
        if (requestIds.isEmpty()) return emptyMap()
        val t = NARA_RANGE_COLLECTION_TARGETS
        val counts =
            dsl
                .select(t.REQUEST_ID, DSL.count().cast(Long::class.java))
                .from(t)
                .where(t.REQUEST_ID.`in`(requestIds))
                .and(t.STATUS.`in`("QUEUED", "RUNNING", "RETRY_WAIT"))
                .groupBy(t.REQUEST_ID)
                .limit(requestIds.size + 1)
                .fetch()
        if (counts.size > requestIds.size) throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        val byId = counts.associate { it.value1()!! to it.value2()!! }
        return requestIds.associateWith { byId[it] ?: 0L }
    }

    /** 접수 당시 합계·원선택과 현재 활성 target 수를 구분해 복원한다. */
    private fun toResult(
        row: NaraRangeCollectionRequestsRecord,
        groups: Set<NaraCollectionCoverageGroup>,
        activeTargetCount: Long,
    ): NaraRangeRequestResult =
        NaraRangeRequestResult(
            row.id!!,
            row.requestKey!!,
            NaraRangeRequestStatus.valueOf(row.status!!),
            row.acceptedAt!!.toInstant(),
            row.actor!!,
            NaraRangeSelection(
                row.windowStart!!.toInstant(),
                row.windowEndExclusive!!.toInstant(),
                groups,
                NaraRangeCollectionProfile.valueOf(row.collectionProfile!!),
            ),
            NaraRangeRequestMode.valueOf(row.mode!!),
            row.pageSize!!,
            row.reason!!,
            row.forceConfirmed!!,
            NaraRangePlanSummary(
                row.selectedSeconds!!,
                row.acceptedSeconds!!,
                row.excludedSeconds!!,
                row.conflictingSeconds!!,
                row.selectedIntervalCount!!,
                row.acceptedIntervalCount!!,
                row.excludedIntervalCount!!,
                row.conflictingIntervalCount!!,
                row.targetCount!!,
                row.selectionFullyScheduled!!,
            ),
            activeTargetCount,
        )

    private fun toInterval(row: NaraRangeCollectionRequestIntervalsRecord) =
        NaraRangePlannedInterval(
            group(row.sourceOperation!!, row.queryType!!),
            NaraCoverageInterval(row.windowStart!!.toInstant(), row.windowEndExclusive!!.toInstant()),
            NaraRangeIntervalKind.valueOf(row.kind!!),
            row.reason?.let(NaraRangeIntervalReason::valueOf),
            row.failureCount,
            row.nextEligibleAt?.toInstant(),
            row.conflictingTargetId,
            row.reservationStatus?.let(NaraRangeReservationStatus::valueOf),
        )

    private fun group(
        source: String,
        query: String,
    ) = NaraCollectionCoverageGroup(NaraSourceOperation.valueOf(source), NaraBidNoticeQueryType.valueOf(query))

    /** use case가 Int 범위까지 검증한 0기준 페이지를 SQL 행 offset으로 변환한다. */
    private fun offset(query: NaraRangePageQuery) = (query.page.toLong() * query.size).toInt()
}

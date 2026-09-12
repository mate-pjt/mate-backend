package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangePlanningSnapshotPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningEvidence
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningReservation
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningSnapshot
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEventType
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlanner
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeReservationStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PLANS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_VERIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_POLICY_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGET_GROUPS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 호출자의 읽기/접수 transaction을 유지한다. 접수의 READ_COMMITTED를 오래된 읽기 snapshot으로 바꾸지 않는다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeReservationSnapshotReader(
    private val dsl: DSLContext,
) : NaraRangePlanningSnapshotPort {
    override fun read(
        selection: NaraRangeSelection,
        asOf: Instant,
    ): NaraRangePlanningSnapshot = NaraRangePlanningSnapshot(evidence(selection, asOf), events(selection), reservations(selection))

    /** 실패 run의 부분 그룹 인증도 포함하며 삭제된 run과 판단 시각 이후 인증만 제외한다. */
    private fun evidence(
        selection: NaraRangeSelection,
        asOf: Instant,
    ): List<NaraRangePlanningEvidence> {
        val v = NARA_COLLECTION_COVERAGE_VERIFICATIONS
        val p = NARA_COLLECTION_COVERAGE_PLANS
        val r = NARA_COLLECTION_RUNS
        return bounded(
            dsl
                .select(v.COLLECTION_RUN_ID, v.SOURCE_OPERATION, v.QUERY_TYPE, p.WINDOW_START, p.WINDOW_END_EXCLUSIVE, v.VERIFIED_AT)
                .from(v)
                .join(p)
                .on(p.COLLECTION_RUN_ID.eq(v.COLLECTION_RUN_ID))
                .join(r)
                .on(r.ID.eq(v.COLLECTION_RUN_ID))
                .where(r.DELETED_AT.isNull)
                .and(v.VERIFIED_AT.le(asOf.atOffset(ZoneOffset.UTC)))
                .and(overlap(p.WINDOW_START, p.WINDOW_END_EXCLUSIVE, selection))
                .and(groups(v.SOURCE_OPERATION, v.QUERY_TYPE, selection))
                .limit(NaraRangeRequestPlanner.MAX_ROWS + 1)
                .fetch(),
        ).map {
            val group = group(it[v.SOURCE_OPERATION]!!, it[v.QUERY_TYPE]!!)
            NaraRangePlanningEvidence(
                "${it[v.COLLECTION_RUN_ID]}:${group.sourceOperation.name}:${group.queryType.name}",
                group,
                NaraCoverageInterval(it[p.WINDOW_START]!!.toInstant(), it[p.WINDOW_END_EXCLUSIVE]!!.toInstant()),
                it[v.VERIFIED_AT]!!.toInstant(),
            )
        }
    }

    /** 겹친 전체 event를 읽어 reset 이전 이력도 보존한다. 최근 N개로 잘라 실패 제한을 지우지 않는다. */
    private fun events(selection: NaraRangeSelection): List<NaraRangePolicyEvent> {
        val e = NARA_RANGE_COLLECTION_POLICY_EVENTS
        return bounded(
            dsl
                .selectFrom(e)
                .where(overlap(e.WINDOW_START, e.WINDOW_END_EXCLUSIVE, selection))
                .and(groups(e.SOURCE_OPERATION, e.QUERY_TYPE, selection))
                .limit(NaraRangeRequestPlanner.MAX_ROWS + 1)
                .fetch(),
        ).map {
            val group = group(it.sourceOperation!!, it.queryType!!)
            NaraRangePolicyEvent(
                it.eventId!!,
                it.policySequence!!,
                group,
                NaraCoverageInterval(it.windowStart!!.toInstant(), it.windowEndExclusive!!.toInstant()),
                NaraRangePolicyEventType.valueOf(it.eventType!!),
                it.confirmedAt!!.toInstant(),
                it.attemptId,
                it.verificationRunId?.let { run -> "$run:${group.sourceOperation.name}:${group.queryType.name}" },
            )
        }
    }

    /** HELD/검토 필요 예약은 만료 시각과 무관하게 차단한다. 별도 확정된 해제만 제외한다. */
    private fun reservations(selection: NaraRangeSelection): List<NaraRangePlanningReservation> {
        val g = NARA_RANGE_COLLECTION_TARGET_GROUPS
        return bounded(
            dsl
                .selectFrom(g)
                .where(g.RESERVATION_STATUS.`in`("HELD", "NEEDS_REVIEW"))
                .and(overlap(g.WINDOW_START, g.WINDOW_END_EXCLUSIVE, selection))
                .and(groups(g.SOURCE_OPERATION, g.QUERY_TYPE, selection))
                .limit(NaraRangeRequestPlanner.MAX_ROWS + 1)
                .fetch(),
        ).map {
            NaraRangePlanningReservation(
                it.targetId!!,
                group(it.sourceOperation!!, it.queryType!!),
                NaraCoverageInterval(it.windowStart!!.toInstant(), it.windowEndExclusive!!.toInstant()),
                NaraRangeReservationStatus.valueOf(it.reservationStatus!!),
            )
        }
    }

    /** 원문을 물질화하지 않고 종류별 limit+1의 초과 행을 mapper 전에 검출한다. */
    private fun <T> bounded(rows: List<T>): List<T> {
        if (rows.size > NaraRangeRequestPlanner.MAX_ROWS) throw MateException(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        return rows
    }

    /** 끝점만 맞닿은 구간은 겹치지 않는 실제 반개구간 조건이다. */
    private fun overlap(
        start: Field<OffsetDateTime?>,
        end: Field<OffsetDateTime?>,
        selection: NaraRangeSelection,
    ): Condition =
        start.lt(selection.windowEndExclusive.atOffset(ZoneOffset.UTC)).and(end.gt(selection.windowStart.atOffset(ZoneOffset.UTC)))

    /** 선택한 업무·조회 기준의 조합만 포함하고 임의의 교차곱으로 확대하지 않는다. */
    private fun groups(
        source: Field<String?>,
        query: Field<String?>,
        selection: NaraRangeSelection,
    ): Condition = DSL.or(selection.expectedGroups.map { source.eq(it.sourceOperation.name).and(query.eq(it.queryType.name)) })

    private fun group(
        source: String,
        query: String,
    ) = NaraCollectionCoverageGroup(NaraSourceOperation.valueOf(source), NaraBidNoticeQueryType.valueOf(query))
}

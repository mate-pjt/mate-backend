package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAdmissionCounts
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeRequestSaveCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ACTOR_GUARDS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_GROUP_GUARDS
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
import java.time.Instant
import java.time.ZoneOffset

/** generated jOOQ와 unique/FK를 사용하며 외부 I/O나 application service 호출을 하지 않는다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeReservationAdapter(
    private val dsl: DSLContext,
) : NaraRangeReservationPort {
    override fun lockActor(actor: String) {
        val a = NARA_RANGE_COLLECTION_ACTOR_GUARDS
        dsl
            .insertInto(a)
            .set(a.ACTOR, actor)
            .onConflict(a.ACTOR)
            .doNothing()
            .execute()
        dsl
            .select(a.ACTOR)
            .from(a)
            .where(a.ACTOR.eq(actor))
            .forUpdate()
            .fetchOne()
            ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    override fun countAdmission(
        actor: String,
        asOf: Instant,
    ): NaraRangeAdmissionCounts {
        val r = NARA_RANGE_COLLECTION_REQUESTS
        val t = NARA_RANGE_COLLECTION_TARGETS
        val active =
            DSL.exists(
                dsl
                    .selectOne()
                    .from(t)
                    .where(t.REQUEST_ID.eq(r.ID))
                    .and(t.STATUS.`in`("QUEUED", "RUNNING", "RETRY_WAIT")),
            )
        val result =
            dsl
                .select(
                    DSL.count().filterWhere(r.ACCEPTED_AT.ge(asOf.minusSeconds(60).atOffset(ZoneOffset.UTC))).cast(Long::class.java),
                    DSL.count().filterWhere(r.STATUS.eq("ACCEPTED").and(active)).cast(Long::class.java),
                ).from(r)
                .where(r.ACTOR.eq(actor))
                .fetchOne()!!
        return NaraRangeAdmissionCounts(result.value1()!!, result.value2()!!)
    }

    override fun lockGroups(groups: Set<NaraCollectionCoverageGroup>) {
        val g = NARA_RANGE_COLLECTION_GROUP_GUARDS
        // 모든 접수자가 같은 여섯 키 순서를 사용한다. 기다린 뒤의 사실 조회는 caller의 READ_COMMITTED에서 수행한다.
        for (group in groups.sortedWith(compareBy({ it.sourceOperation.name }, { it.queryType.name }))) {
            dsl
                .select(g.POLICY_SEQUENCE)
                .from(g)
                .where(g.SOURCE_OPERATION.eq(group.sourceOperation.name))
                .and(g.QUERY_TYPE.eq(group.queryType.name))
                .forUpdate()
                .fetchOne()
                ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
    }

    override fun insertRequest(command: NaraRangeRequestSaveCommand): Long? {
        val r = NARA_RANGE_COLLECTION_REQUESTS
        val plan = command.plan
        val summary = plan.summary
        val record =
            dsl.newRecord(r).apply {
                requestKey = command.requestKey
                bodyFingerprint = command.bodyFingerprint
                actor = command.actor
                acceptedAt = command.acceptedAt.atOffset(ZoneOffset.UTC)
                status = if (plan.noAction) "NO_ACTION" else "ACCEPTED"
                mode = plan.mode.name
                collectionProfile = plan.selection.collectionProfile.name
                pageSize = plan.pageSize
                reason = command.reason
                forceConfirmed = command.forceConfirmed
                windowStart = plan.selection.windowStart.atOffset(ZoneOffset.UTC)
                windowEndExclusive =
                    plan.selection.windowEndExclusive.atOffset(ZoneOffset.UTC)
                selectedSeconds = summary.selectedGroupDurationSeconds
                acceptedSeconds = summary.acceptedGroupDurationSeconds
                excludedSeconds = summary.excludedGroupDurationSeconds
                conflictingSeconds = summary.conflictingGroupDurationSeconds
                selectedIntervalCount = summary.selectedIntervalCount
                acceptedIntervalCount = summary.acceptedIntervalCount
                excludedIntervalCount = summary.excludedIntervalCount
                conflictingIntervalCount = summary.conflictingIntervalCount
                targetCount = summary.targetCount
                selectionFullyScheduled = summary.selectionFullyScheduled
            }
        return dsl
            .insertInto(r)
            .set(record)
            .onConflict(r.REQUEST_KEY)
            .doNothing()
            .returningResult(r.ID)
            .fetchOne()
            ?.value1()
    }

    override fun savePlan(
        requestId: Long,
        plan: NaraRangeRequestPlan,
        queueDeadlineAt: Instant,
    ) {
        // target ID를 한 SQL에서 반환받고 그룹 예약을 묶어 저장하여 target별 읽기 왕복을 만들지 않는다.
        saveTargets(requestId, plan, queueDeadlineAt)
        val i = NARA_RANGE_COLLECTION_REQUEST_INTERVALS
        val intervals =
            plan.intervals.mapIndexed { ordinal, interval ->
                dsl.newRecord(i).apply {
                    this.requestId = requestId
                    this.ordinal = ordinal
                    sourceOperation = interval.group.sourceOperation.name
                    queryType = interval.group.queryType.name
                    windowStart = interval.window.start.atOffset(ZoneOffset.UTC)
                    windowEndExclusive =
                        interval.window.endExclusive.atOffset(ZoneOffset.UTC)
                    kind = interval.kind.name
                    reason = interval.reason?.name
                    failureCount = interval.failureCount
                    nextEligibleAt = interval.nextEligibleAt?.atOffset(ZoneOffset.UTC)
                    conflictingTargetId = interval.conflictingTargetId
                    reservationStatus = interval.reservationStatus?.name
                }
            }
        if (intervals.isNotEmpty()) dsl.batchInsert(intervals).execute()
    }

    /** insert 승자가 가진 실제 target만 저장하고 부모 window 복합 FK에 맞는 그룹 행을 묶어 추가한다. */
    private fun saveTargets(
        requestId: Long,
        plan: NaraRangeRequestPlan,
        queueDeadlineAt: Instant,
    ) {
        if (plan.targets.isEmpty()) return
        val t = NARA_RANGE_COLLECTION_TARGETS
        val insert = dsl.insertInto(t, t.REQUEST_ID, t.ORDINAL, t.WINDOW_START, t.WINDOW_END_EXCLUSIVE, t.STATUS, t.QUEUE_DEADLINE_AT)
        plan.targets.forEachIndexed { ordinal, target ->
            insert.values(
                requestId,
                ordinal,
                target.window.start.atOffset(ZoneOffset.UTC),
                target.window.endExclusive.atOffset(ZoneOffset.UTC),
                "QUEUED",
                queueDeadlineAt.atOffset(ZoneOffset.UTC),
            )
        }
        val ids = insert.returningResult(t.ID, t.ORDINAL).fetch().associate { it[t.ORDINAL]!! to it[t.ID]!! }
        if (ids.size != plan.targets.size) throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        val g = NARA_RANGE_COLLECTION_TARGET_GROUPS
        val rows =
            plan.targets.flatMapIndexed { ordinal, target ->
                target.expectedGroups.map { group ->
                    dsl.newRecord(g).apply {
                        targetId = ids.getValue(ordinal)
                        sourceOperation = group.sourceOperation.name
                        queryType = group.queryType.name
                        windowStart = target.window.start.atOffset(ZoneOffset.UTC)
                        windowEndExclusive =
                            target.window.endExclusive.atOffset(ZoneOffset.UTC)
                        reservationStatus = "HELD"
                    }
                }
            }
        dsl.batchInsert(rows).execute()
    }
}

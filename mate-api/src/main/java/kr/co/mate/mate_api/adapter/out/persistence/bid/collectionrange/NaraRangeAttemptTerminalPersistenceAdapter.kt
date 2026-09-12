package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptTerminalPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailurePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEventType
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PAGES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_VERIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_ATTEMPT_TERMINALS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_ATTEMPT_TERMINAL_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_GROUP_GUARDS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_POLICY_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGET_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.ZoneOffset

/** caller의 group/target/run 잠금 아래 generated jOOQ로 불변 종료 행을 저장한다. 원문·행 identity 배열을 읽지 않는다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeAttemptTerminalPersistenceAdapter(
    private val dsl: DSLContext,
) : NaraRangeAttemptTerminalPort {
    override fun findReceipt(attemptId: Long): NaraRangeAttemptTerminal? {
        val t = NARA_RANGE_ATTEMPT_TERMINALS
        val row = dsl.selectFrom(t).where(t.ATTEMPT_ID.eq(attemptId)).fetchOne() ?: return null
        val g = NARA_RANGE_ATTEMPT_TERMINAL_GROUPS
        val rows =
            dsl
                .selectFrom(g)
                .where(g.ATTEMPT_ID.eq(attemptId))
                .orderBy(g.ORDINAL)
                .limit(7)
                .fetch()
        if (rows.size !in 1..6) invalid()
        val a = NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
        val expected =
            dsl
                .select(a.SOURCE_OPERATION, a.QUERY_TYPE)
                .from(a)
                .where(a.ATTEMPT_ID.eq(attemptId))
                .limit(7)
                .fetch()
                .map { it[a.SOURCE_OPERATION] to it[a.QUERY_TYPE] }
                .toSet()
        if (expected != rows.map { it.sourceOperation to it.queryType }.toSet()) invalid()
        return stored {
            NaraRangeAttemptTerminal(
                row.requestId!!,
                row.targetId!!,
                NaraRangeWriteOwnership(attemptId, row.collectionRunId!!, row.claimKey!!, row.generation!!),
                NaraRangeTerminalOutcome.valueOf(row.outcome!!),
                rows.mapNotNull {
                    it.reportedFailureKind?.let { kind ->
                        NaraRangeFinalGroupFailure(
                            group(it.sourceOperation!!, it.queryType!!),
                            NaraRangeFinalFailureKind.valueOf(kind),
                        )
                    }
                },
                row.terminalAt!!.toInstant(),
                NaraRangeTargetStatus.valueOf(row.targetStatus!!),
                rows.map {
                    NaraRangeTerminalGroupResult(
                        group(it.sourceOperation!!, it.queryType!!),
                        NaraRangeTerminalGroupOutcome.valueOf(it.outcome!!),
                        it.maxConsecutiveFailureCount!!,
                        it.nextEligibleAt?.toInstant(),
                    )
                },
            )
        }
    }

    override fun verifiedGroups(runId: Long): Set<NaraCollectionCoverageGroup> {
        val v = NARA_COLLECTION_COVERAGE_VERIFICATIONS
        val rows =
            dsl
                .select(v.SOURCE_OPERATION, v.QUERY_TYPE)
                .from(v)
                .where(v.COLLECTION_RUN_ID.eq(runId))
                .limit(7)
                .fetch()
        if (rows.size > 6) limit()
        return rows.map { group(it[v.SOURCE_OPERATION]!!, it[v.QUERY_TYPE]!!) }.toSet()
    }

    override fun terminalFailureGroups(runId: Long): Set<NaraCollectionCoverageGroup> {
        val p = NARA_COLLECTION_COVERAGE_PAGES
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val rows =
            dsl
                .selectDistinct(p.SOURCE_OPERATION, p.QUERY_TYPE)
                .from(p)
                .join(j)
                .on(j.ID.eq(p.PROCESSING_JOB_ID))
                .where(p.COLLECTION_RUN_ID.eq(runId))
                .and(j.COLLECTION_RUN_ID.eq(runId))
                .and(j.COLLECTION_OPERATION.eq("BID_NOTICE_LIST"))
                .and(j.PAYLOAD_TYPE.eq("BID_NOTICE_LIST"))
                .and(j.DELETED_AT.isNull)
                .and(
                    j.STATUS
                        .eq("FAILED")
                        .or(j.STATUS.eq("PARTIALLY_PROCESSED").and(j.FAILED_ITEM_COUNT.gt(0))),
                ).limit(7)
                .fetch()
        if (rows.size > 6) limit()
        return rows.map { group(it[p.SOURCE_OPERATION]!!, it[p.QUERY_TYPE]!!) }.toSet()
    }

    override fun policyHistory(plan: NaraCollectionCoveragePlan): List<NaraRangePolicyEvent> {
        val e = NARA_RANGE_COLLECTION_POLICY_EVENTS
        val groups =
            DSL.or(
                plan.expectedGroups.map { group ->
                    e.SOURCE_OPERATION.eq(group.sourceOperation.name).and(e.QUERY_TYPE.eq(group.queryType.name))
                },
            )
        val rows =
            dsl
                .selectFrom(e)
                .where(e.WINDOW_START.lt(plan.windowEndExclusive.atOffset(ZoneOffset.UTC)))
                .and(e.WINDOW_END_EXCLUSIVE.gt(plan.windowStart.atOffset(ZoneOffset.UTC)))
                .and(groups)
                .limit(NaraRangeFailurePolicy.MAX_EVENTS + 1)
                .fetch()
        if (rows.size > NaraRangeFailurePolicy.MAX_EVENTS) limit()
        return rows.map { row ->
            stored {
                val group = group(row.sourceOperation!!, row.queryType!!)
                NaraRangePolicyEvent(
                    row.eventId!!,
                    row.policySequence!!,
                    group,
                    NaraCoverageInterval(row.windowStart!!.toInstant(), row.windowEndExclusive!!.toInstant()),
                    NaraRangePolicyEventType.valueOf(row.eventType!!),
                    row.confirmedAt!!.toInstant(),
                    row.attemptId,
                    row.verificationRunId?.let { "$it:${group.sourceOperation.name}:${group.queryType.name}" },
                )
            }
        }
    }

    override fun saveEvents(events: List<NaraRangePolicyEvent>) {
        if (events.size > 6 || events.map { it.group }.toSet().size != events.size) invalid()
        val e = NARA_RANGE_COLLECTION_POLICY_EVENTS
        val g = NARA_RANGE_COLLECTION_GROUP_GUARDS
        for (event in events) {
            // 이미 잠근 그룹의 바로 다음 순서만 허용한다. timestamp/DB PK로 순서를 대신하지 않는다.
            val changed =
                dsl
                    .update(g)
                    .set(g.POLICY_SEQUENCE, event.policySequence)
                    .where(g.SOURCE_OPERATION.eq(event.group.sourceOperation.name))
                    .and(g.QUERY_TYPE.eq(event.group.queryType.name))
                    .and(g.POLICY_SEQUENCE.eq(event.policySequence - 1))
                    .execute()
            if (changed != 1) invalid()
            val run = event.verificationId?.substringBefore(':')?.toLongOrNull()
            if ((event.type == NaraRangePolicyEventType.VERIFIED_SUCCESS) != (run != null)) invalid()
            dsl
                .insertInto(e)
                .set(e.EVENT_ID, event.eventId)
                .set(e.SOURCE_OPERATION, event.group.sourceOperation.name)
                .set(e.QUERY_TYPE, event.group.queryType.name)
                .set(e.POLICY_SEQUENCE, event.policySequence)
                .set(e.WINDOW_START, event.window.start.atOffset(ZoneOffset.UTC))
                .set(e.WINDOW_END_EXCLUSIVE, event.window.endExclusive.atOffset(ZoneOffset.UTC))
                .set(e.EVENT_TYPE, event.type.name)
                .set(e.CONFIRMED_AT, event.confirmedAt.atOffset(ZoneOffset.UTC))
                .set(e.ATTEMPT_ID, event.attemptId)
                .set(e.VERIFICATION_RUN_ID, run)
                .execute()
        }
    }

    override fun saveTargetTransition(
        binding: NaraRangeAttemptBinding,
        status: NaraRangeTargetStatus,
    ) {
        if (status !in
            setOf(NaraRangeTargetStatus.SUCCEEDED, NaraRangeTargetStatus.RETRY_WAIT, NaraRangeTargetStatus.NEEDS_REVIEW)
        ) {
            invalid()
        }
        val t = NARA_RANGE_COLLECTION_TARGETS
        if (dsl
                .update(t)
                .set(t.STATUS, status.name)
                .where(t.ID.eq(binding.targetId))
                .and(t.CURRENT_ATTEMPT_ID.eq(binding.attemptId))
                .and(t.STATUS.eq("RUNNING"))
                .execute() != 1
        ) {
            invalid()
        }
        val g = NARA_RANGE_COLLECTION_TARGET_GROUPS
        val changed =
            dsl
                .update(g)
                .set(g.RESERVATION_STATUS, if (status == NaraRangeTargetStatus.RETRY_WAIT) "HELD" else "RELEASED")
                .where(g.TARGET_ID.eq(binding.targetId))
                .and(g.RESERVATION_STATUS.eq("HELD"))
                .execute()
        if (changed != binding.targetIdentity.coveragePlan.expectedGroups.size) invalid()
    }

    override fun saveReceipt(receipt: NaraRangeAttemptTerminal): NaraRangeAttemptTerminal {
        val t = NARA_RANGE_ATTEMPT_TERMINALS
        val owner = receipt.ownership
        if (receipt.groups.size !in 1..6 ||
            receipt.groups
                .map { it.group }
                .toSet()
                .size != receipt.groups.size
        ) {
            invalid()
        }
        dsl
            .insertInto(t)
            .set(t.ATTEMPT_ID, owner.attemptId)
            .set(t.TARGET_ID, receipt.targetId)
            .set(t.REQUEST_ID, receipt.requestId)
            .set(t.COLLECTION_RUN_ID, owner.runId)
            .set(t.CLAIM_KEY, owner.claimKey)
            .set(t.GENERATION, owner.generation)
            .set(t.OUTCOME, receipt.outcome.name)
            .set(t.TERMINAL_AT, receipt.terminalAt.atOffset(ZoneOffset.UTC))
            .set(t.TARGET_STATUS, receipt.targetStatus.name)
            .execute()
        val g = NARA_RANGE_ATTEMPT_TERMINAL_GROUPS
        val reports = receipt.failedGroups.associate { it.group to it.failureKind }
        for ((index, result) in receipt.groups.withIndex()) {
            dsl
                .insertInto(g)
                .set(g.ATTEMPT_ID, owner.attemptId)
                .set(g.COLLECTION_RUN_ID, owner.runId)
                .set(g.ORDINAL, index + 1)
                .set(g.SOURCE_OPERATION, result.group.sourceOperation.name)
                .set(g.QUERY_TYPE, result.group.queryType.name)
                .set(g.REPORTED_FAILURE_KIND, reports[result.group]?.name)
                .set(g.OUTCOME, result.outcome.name)
                .set(g.MAX_CONSECUTIVE_FAILURE_COUNT, result.maxConsecutiveFailureCount)
                .set(g.NEXT_ELIGIBLE_AT, result.nextEligibleAt?.atOffset(ZoneOffset.UTC))
                .set(g.VERIFICATION_RUN_ID, if (result.outcome == NaraRangeTerminalGroupOutcome.VERIFIED) owner.runId else null)
                .execute()
        }
        return findReceipt(owner.attemptId) ?: invalid()
    }

    /** 알 수 없는 저장 enum/필수값을 500으로 내보내지 않고 안전한 전체 손상 오류로 닫는다. */
    private fun <T> stored(block: () -> T): T =
        try {
            block()
        } catch (_: IllegalArgumentException) {
            invalid()
        } catch (_: NullPointerException) {
            invalid()
        }

    private fun group(
        source: String,
        query: String,
    ): NaraCollectionCoverageGroup =
        stored {
            NaraCollectionCoverageGroup(NaraSourceOperation.valueOf(source), NaraBidNoticeQueryType.valueOf(query))
        }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private fun limit(): Nothing = throw MateException(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
}

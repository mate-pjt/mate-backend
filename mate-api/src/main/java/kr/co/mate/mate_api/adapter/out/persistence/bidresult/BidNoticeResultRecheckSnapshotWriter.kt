package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckSnapshotInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckTargetInsertItem
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 확정된 due group을 SUMMARY target, result 연결, reservation과 0건 marker로 원자 저장한다. */
@Component
class BidNoticeResultRecheckSnapshotWriter(
    private val dsl: DSLContext,
    private val snapshotReader: BidNoticeResultRecheckSnapshotReader,
) {
    fun insert(command: BidNoticeResultRecheckSnapshotInsertCommand): List<BidNoticeResultRecheckTargetRecord> {
        validate(command)
        command.targets.forEach { item ->
            val targetId = insertTarget(command, item)
            insertTargetResults(targetId, item)
            insertReservations(command, targetId, item)
        }
        insertMarker(command)
        return snapshotReader.findTargets(command.collectionRunId)
    }

    private fun insertTarget(
        command: BidNoticeResultRecheckSnapshotInsertCommand,
        item: BidNoticeResultRecheckTargetInsertItem,
    ): Long =
        dsl
            .insertInto(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID, command.collectionRunId)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE, SUMMARY)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION, item.sourceOperation.name)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID, item.group.bidNoticeId)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID, null as Long?)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE, item.group.businessType.name)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.RECHECK_PHASE, item.group.phase.name)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.SELECTED_NEXT_CHECK_AT, item.group.selectedNextCheckAt)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.SELECTED_BASE_OPEN_AT, item.group.selectedBaseOpenAt)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.DIRECT_REQUEST_KEY, item.requestKey)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME, PENDING)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.CREATED_AT, command.createdAt)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, command.createdAt)
            .returning(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            .fetchOne(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            ?: persistenceError("BID_RESULT recheck target을 저장하지 못했습니다.")

    private fun insertTargetResults(
        targetId: Long,
        item: BidNoticeResultRecheckTargetInsertItem,
    ) {
        item.group.activeBidResultIds.forEach { bidResultId ->
            val affected =
                dsl
                    .insertInto(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
                    .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID, targetId)
                    .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_NOTICE_ID, item.group.bidNoticeId)
                    .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID, bidResultId)
                    .execute()
            if (affected != 1) persistenceError("BID_RESULT recheck target-result 연결 저장 건수가 올바르지 않습니다.")
        }
    }

    private fun insertReservations(
        command: BidNoticeResultRecheckSnapshotInsertCommand,
        targetId: Long,
        item: BidNoticeResultRecheckTargetInsertItem,
    ) {
        item.group.states.forEach { state ->
            val affected =
                dsl
                    .insertInto(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RECHECK_STATE_ID, state.id)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.COLLECTION_RUN_ID, command.collectionRunId)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.TARGET_ID, targetId)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.BID_NOTICE_ID, item.group.bidNoticeId)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.TARGET_STAGE, SUMMARY)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.STATE_PHASE, state.phase.name)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.TARGET_PHASE, item.group.phase.name)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.SELECTED_NEXT_CHECK_AT, state.nextCheckAt)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.SELECTED_BASE_OPEN_AT, state.baseOpenAt)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.RESERVED_AT, command.createdAt)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.CREATED_AT, command.createdAt)
                    .set(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.UPDATED_AT, command.createdAt)
                    .execute()
            if (affected != 1) persistenceError("BID_RESULT recheck state reservation 저장 건수가 올바르지 않습니다.")
        }
    }

    private fun insertMarker(command: BidNoticeResultRecheckSnapshotInsertCommand) {
        val affected =
            dsl
                .insertInto(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS)
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.COLLECTION_OPERATION, NaraCollectionRunOperation.BID_RESULT.name)
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.REQUESTED_LIMIT, command.requestedLimit)
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT, command.targets.size)
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_RECHECK_STATE_COUNT, command.targets.sumOf { it.group.states.size })
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.CREATED_AT, command.createdAt)
                .set(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.UPDATED_AT, command.createdAt)
                .execute()
        if (affected != 1) persistenceError("BID_RESULT recheck Run marker 저장 건수가 올바르지 않습니다.")
    }

    private fun validate(command: BidNoticeResultRecheckSnapshotInsertCommand) {
        if (command.collectionRunId <= 0 ||
            command.requestedLimit !in 1..MAX_TARGET_LIMIT ||
            command.targets.size > command.requestedLimit
        ) {
            persistenceError("BID_RESULT recheck snapshot 저장 명령이 올바르지 않습니다.")
        }
        if (command.targets.distinctBy { it.group.bidNoticeId }.size != command.targets.size ||
            command.targets.distinctBy(BidNoticeResultRecheckTargetInsertItem::requestKey).size != command.targets.size
        ) {
            persistenceError("BID_RESULT recheck snapshot의 공고 또는 requestKey가 중복됐습니다.")
        }
        command.targets.forEach { item ->
            val expectedNextCheckAt = item.group.states.minOfOrNull { it.nextCheckAt }
            val expectedBaseOpenAt =
                item.group.states
                    .mapNotNull { it.baseOpenAt }
                    .minOrNull()
            if (expectedNextCheckAt == null ||
                !sameInstant(item.group.selectedNextCheckAt, expectedNextCheckAt) ||
                !sameNullableInstant(item.group.selectedBaseOpenAt, expectedBaseOpenAt) ||
                item.group.activeBidResultIds
                    .distinct()
                    .size != item.group.activeBidResultIds.size
            ) {
                persistenceError("BID_RESULT recheck target의 선정 snapshot이 결정 규칙과 일치하지 않습니다.")
            }
        }
    }

    private fun sameInstant(
        left: OffsetDateTime,
        right: OffsetDateTime,
    ): Boolean = left.toInstant().equals(right.toInstant())

    private fun sameNullableInstant(
        left: OffsetDateTime?,
        right: OffsetDateTime?,
    ): Boolean =
        when {
            left == null || right == null -> left == null && right == null
            else -> sameInstant(left, right)
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val SUMMARY = "SUMMARY"
        const val PENDING = "PENDING"
        const val MAX_TARGET_LIMIT = 100
    }
}

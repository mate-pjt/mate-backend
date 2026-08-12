package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckTargetRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** collectionRunKey에 고정된 recheck Run과 target snapshot을 원본 저장값 그대로 복원한다. */
@Component
class BidNoticeResultRecheckSnapshotReader(
    private val dsl: DSLContext,
) {
    fun findRunByKey(collectionRunKey: String): BidNoticeResultRecheckRunRecord? {
        val operationCount = DSL.count(NARA_COLLECTION_RUN_OPERATIONS.ID)
        val row =
            dsl
                .select(
                    NARA_COLLECTION_RUNS.ID,
                    NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY,
                    NARA_COLLECTION_RUNS.COLLECTION_MODE,
                    NARA_COLLECTION_RUNS.WINDOW_START,
                    NARA_COLLECTION_RUNS.WINDOW_END,
                    NARA_COLLECTION_RUNS.STATUS,
                    NARA_COLLECTION_RUNS.DELETED_AT,
                    operationCount,
                    BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.REQUESTED_LIMIT,
                    BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT,
                    BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_RECHECK_STATE_COUNT,
                ).from(NARA_COLLECTION_RUNS)
                .leftJoin(NARA_COLLECTION_RUN_OPERATIONS)
                .on(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(NARA_COLLECTION_RUNS.ID))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .leftJoin(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS)
                .on(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.COLLECTION_RUN_ID.eq(NARA_COLLECTION_RUNS.ID))
                .where(NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY.eq(collectionRunKey))
                .groupBy(NARA_COLLECTION_RUNS.ID, BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.COLLECTION_RUN_ID)
                .fetchOne() ?: return null

        val collectionRunId = required(row[NARA_COLLECTION_RUNS.ID], "collection run ID가 없습니다.")
        return BidNoticeResultRecheckRunRecord(
            collectionRunId = collectionRunId,
            collectionRunKey = required(row[NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY], "collectionRunKey가 없습니다."),
            collectionMode = enumValue(row[NARA_COLLECTION_RUNS.COLLECTION_MODE], "collection mode"),
            windowStart = required(row[NARA_COLLECTION_RUNS.WINDOW_START], "windowStart가 없습니다."),
            windowEnd = required(row[NARA_COLLECTION_RUNS.WINDOW_END], "windowEnd가 없습니다."),
            runStatus = enumValue(row[NARA_COLLECTION_RUNS.STATUS], "collection run status"),
            deletedAt = row[NARA_COLLECTION_RUNS.DELETED_AT],
            operationStatus = findBidResultOperationStatus(collectionRunId),
            operationCount = required(row[operationCount], "operation count가 없습니다."),
            requestedLimit = row[BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.REQUESTED_LIMIT],
            selectedTargetCount = row[BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT],
            selectedRecheckStateCount = row[BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_RECHECK_STATE_COUNT],
            targets = findTargets(collectionRunId),
        )
    }

    fun findTargets(collectionRunId: Long): List<BidNoticeResultRecheckTargetRecord> {
        val reservationCount = DSL.count(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.ID)
        return dsl
            .select(
                BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.RECHECK_PHASE,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.SELECTED_BASE_OPEN_AT,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.SELECTED_NEXT_CHECK_AT,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.DIRECT_REQUEST_KEY,
                reservationCount,
            ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID))
            .leftJoin(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS)
            .on(BID_NOTICE_RESULT_RECHECK_STATE_RESERVATIONS.TARGET_ID.eq(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID))
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE.eq(SUMMARY))
            .groupBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID, BID_NOTICES.ID)
            .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            .fetch { row ->
                BidNoticeResultRecheckTargetRecord(
                    targetId = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "target ID가 없습니다."),
                    collectionRunId = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID], "target Run ID가 없습니다."),
                    bidNoticeId = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID], "target 공고 ID가 없습니다."),
                    bidNoticeNo = required(row[BID_NOTICES.BID_NTCE_NO], "target 공고번호가 없습니다."),
                    bidNoticeOrder = required(row[BID_NOTICES.BID_NTCE_ORD], "target 공고차수가 없습니다."),
                    businessType = enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE], "target 업무 유형"),
                    sourceOperation = enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION], "target source operation"),
                    phase = enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.RECHECK_PHASE], "target recheck phase"),
                    selectedBaseOpenAt = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SELECTED_BASE_OPEN_AT],
                    selectedNextCheckAt =
                        required(
                            row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SELECTED_NEXT_CHECK_AT],
                            "target nextCheckAt이 없습니다.",
                        ),
                    requestKey = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.DIRECT_REQUEST_KEY], "target requestKey가 없습니다."),
                    reservedStateCount = required(row[reservationCount], "target reservation count가 없습니다."),
                )
            }
    }

    private fun findBidResultOperationStatus(collectionRunId: Long): NaraCollectionRunOperationStatus? =
        dsl
            .select(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
            .from(NARA_COLLECTION_RUN_OPERATIONS)
            .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.BID_RESULT.name))
            .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
            .fetchOne(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
            ?.let { enumValue<NaraCollectionRunOperationStatus>(it, "BID_RESULT operation status") }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val SUMMARY = "SUMMARY"
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailCandidate
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailSnapshotContext
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailSnapshotRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryTargetState
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultDetailRequestKey
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SUMMARY_DISCOVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** summary terminal snapshot을 잠그고 DETAIL target, result 연결과 marker를 원자 저장한다. */
@Repository
class BidNoticeResultDetailTargetSnapshotPersistenceAdapter(
    private val dsl: DSLContext,
    private val windowSummaryPageInvariantReader: BidNoticeResultWindowSummaryPageInvariantReader,
) : BidNoticeResultDetailTargetSnapshotPort {
    override fun lockContext(collectionRunId: Long): BidNoticeResultDetailSnapshotContext? {
        val runId =
            dsl
                .select(NARA_COLLECTION_RUNS.ID)
                .from(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne(NARA_COLLECTION_RUNS.ID) ?: return null
        val operationStatus =
            dsl
                .select(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
                .from(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(runId))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.BID_RESULT.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
                ?.let(::operationStatus) ?: return null
        return BidNoticeResultDetailSnapshotContext(
            operationStatus,
            findMarker(collectionRunId),
            findRecheckSelectedCount(collectionRunId),
            findSummaryJobStatuses(collectionRunId),
            findSummaryTargets(collectionRunId),
            findDiscoveries(collectionRunId),
            windowSummaryPageInvariantReader.countViolations(collectionRunId),
            findInitialSelectedCount(collectionRunId),
        )
    }

    private fun findInitialSelectedCount(runId: Long): Int? {
        val marker = NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
        return dsl
            .select(marker.SELECTED_TARGET_COUNT)
            .from(marker)
            .where(marker.COLLECTION_RUN_ID.eq(runId))
            .and(marker.PHASE.eq("BID_RESULT_SUMMARY"))
            .fetchOne(marker.SELECTED_TARGET_COUNT)
    }

    override fun insertSnapshot(
        collectionRunId: Long,
        targets: List<BidNoticeResultDetailTargetInsertItem>,
        finalizedAt: OffsetDateTime,
    ): BidNoticeResultDetailSnapshotRecord {
        validateInsertItems(collectionRunId, targets)
        targets.forEach { item ->
            val targetId = insertTarget(collectionRunId, item, finalizedAt)
            item.targetResultIds.forEach { resultId -> insertTargetResult(targetId, item.bidNoticeId, resultId, finalizedAt) }
        }
        val markerCount =
            dsl
                .insertInto(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS)
                .set(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.COLLECTION_RUN_ID, collectionRunId)
                .set(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.COLLECTION_OPERATION, NaraCollectionRunOperation.BID_RESULT.name)
                .set(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.FINALIZED_AT, finalizedAt)
                .set(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT, targets.size)
                .set(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.CREATED_AT, finalizedAt)
                .set(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.UPDATED_AT, finalizedAt)
                .execute()
        if (markerCount != 1) persistenceError("BID_RESULT detail marker 저장 건수가 올바르지 않습니다.")
        return validateStoredSnapshot(collectionRunId)
    }

    override fun validateStoredSnapshot(collectionRunId: Long): BidNoticeResultDetailSnapshotRecord {
        val marker = findMarker(collectionRunId) ?: persistenceError("BID_RESULT detail marker를 찾을 수 없습니다.")
        val targets =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE.eq(DETAIL))
                .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
                .fetch()
        if (marker.selectedTargetCount != targets.size) persistenceError("detail marker count와 target 수가 일치하지 않습니다.")
        targets.forEach { row ->
            val targetId = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "detail target ID가 없습니다.")
            val operation = sourceOperation(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION])
            val type = businessType(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE])
            val linkCount =
                dsl.fetchCount(
                    dsl
                        .selectOne()
                        .from(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
                        .where(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID.eq(targetId)),
                )
            if (operation.targetStage != BidNoticeResultTargetStage.DETAIL ||
                type !in operation.allowedBusinessTypes ||
                operation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
                (row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID] == null || linkCount != 0) ||
                operation.targetBinding == BidNoticeResultTargetBinding.NOTICE &&
                (row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID] != null || linkCount <= 0)
            ) {
                persistenceError("저장된 detail target-result 기본 불변식이 올바르지 않습니다. targetId=$targetId")
            }
        }
        return marker
    }

    private fun findMarker(collectionRunId: Long): BidNoticeResultDetailSnapshotRecord? =
        dsl
            .select(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT)
            .from(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS)
            .where(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.COLLECTION_OPERATION.eq(NaraCollectionRunOperation.BID_RESULT.name))
            .fetchOne(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT)
            ?.let(::BidNoticeResultDetailSnapshotRecord)

    private fun findRecheckSelectedCount(collectionRunId: Long): Int? =
        dsl
            .select(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT)
            .from(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS)
            .where(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.COLLECTION_RUN_ID.eq(collectionRunId))
            .fetchOne(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT)

    private fun findSummaryJobStatuses(collectionRunId: Long): List<String> =
        dsl
            .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS)
            .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION.`in`(SUMMARY_OPERATIONS))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .fetch(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS)
            .map { required(it, "summary Job 상태가 없습니다.") }

    private fun findSummaryTargets(collectionRunId: Long): List<BidNoticeResultSummaryTargetState> =
        dsl
            .select(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID, BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME)
            .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE.eq(SUMMARY))
            .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION.`in`(SUMMARY_OPERATIONS))
            .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            .fetch { row ->
                BidNoticeResultSummaryTargetState(
                    required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "summary target ID가 없습니다."),
                    required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "summary target outcome이 없습니다."),
                )
            }

    private fun findDiscoveries(collectionRunId: Long): List<BidNoticeResultDetailCandidate> {
        val rows =
            dsl
                .selectDistinct(
                    BID_NOTICE_RESULTS.ID,
                    BID_NOTICE_RESULTS.BID_NOTICE_ID,
                    BID_NOTICES.BID_NTCE_NO,
                    BID_NOTICES.BID_NTCE_ORD,
                    BID_NOTICES.BID_TYPE,
                    BID_NOTICE_RESULTS.RESULT_STATUS,
                ).from(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
                .join(BID_NOTICE_RESULTS)
                .on(BID_NOTICE_RESULTS.ID.eq(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_RESULT_ID))
                .and(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_NOTICE_ID))
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                .where(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .and(BID_NOTICES.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_RESULTS.ID)
                .fetch()
        val resultIds = rows.mapNotNull { it[BID_NOTICE_RESULTS.ID] }
        val states: Map<Long, List<Pair<BidNoticeResultSourceOperation, String>>> =
            if (resultIds.isEmpty()) {
                emptyMap()
            } else {
                dsl
                    .select(
                        BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID,
                        BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION,
                        BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS,
                    ).from(BID_NOTICE_RESULT_SOURCE_STATES)
                    .where(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.`in`(resultIds))
                    .and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull)
                    .fetch { state ->
                        Triple(
                            required(state[BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID], "source state result ID가 없습니다."),
                            sourceOperation(state[BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION]),
                            required(state[BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS], "source state 상태가 없습니다."),
                        )
                    }.groupBy({ it.first }, { it.second to it.third })
            }
        return rows.map { row ->
            val resultId = required(row[BID_NOTICE_RESULTS.ID], "discovery result ID가 없습니다.")
            BidNoticeResultDetailCandidate(
                resultId,
                required(row[BID_NOTICE_RESULTS.BID_NOTICE_ID], "discovery notice ID가 없습니다."),
                required(row[BID_NOTICES.BID_NTCE_NO], "discovery 공고번호가 없습니다."),
                required(row[BID_NOTICES.BID_NTCE_ORD], "discovery 공고차수가 없습니다."),
                businessType(row[BID_NOTICES.BID_TYPE]),
                required(row[BID_NOTICE_RESULTS.RESULT_STATUS], "discovery result 상태가 없습니다."),
                states[resultId].orEmpty().toMap(),
            )
        }
    }

    private fun insertTarget(
        collectionRunId: Long,
        item: BidNoticeResultDetailTargetInsertItem,
        createdAt: OffsetDateTime,
    ): Long =
        dsl
            .insertInto(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID, collectionRunId)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE, DETAIL)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION, item.sourceOperation.name)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID, item.bidNoticeId)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID, item.bidResultId)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.BUSINESS_TYPE, item.businessType.name)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.DIRECT_REQUEST_KEY, item.directRequestKey)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME, PENDING)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.CREATED_AT, createdAt)
            .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, createdAt)
            .returning(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            .fetchOne(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            ?: persistenceError("BID_RESULT detail target을 저장하지 못했습니다.")

    private fun insertTargetResult(
        targetId: Long,
        bidNoticeId: Long,
        bidResultId: Long,
        createdAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .insertInto(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID, targetId)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_NOTICE_ID, bidNoticeId)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID, bidResultId)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.CREATED_AT, createdAt)
                .execute()
        if (affected != 1) persistenceError("BID_RESULT detail target-result 연결을 저장하지 못했습니다.")
    }

    private fun validateInsertItems(
        runId: Long,
        targets: List<BidNoticeResultDetailTargetInsertItem>,
    ) {
        if (targets.distinctBy(BidNoticeResultDetailTargetInsertItem::directRequestKey).size != targets.size) {
            persistenceError("detail target requestKey가 중복됐습니다.")
        }
        targets.forEach { item ->
            val expectedKey =
                BidNoticeResultDetailRequestKey.create(
                    runId,
                    item.sourceOperation,
                    item.bidNoticeId,
                    item.bidResultId,
                )
            if (item.sourceOperation.targetStage != BidNoticeResultTargetStage.DETAIL ||
                item.businessType !in item.sourceOperation.allowedBusinessTypes ||
                item.directRequestKey != expectedKey ||
                item.sourceOperation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
                (item.bidResultId == null || item.targetResultIds.isNotEmpty()) ||
                item.sourceOperation.targetBinding == BidNoticeResultTargetBinding.NOTICE &&
                (item.bidResultId != null || item.targetResultIds.isEmpty())
            ) {
                persistenceError("detail target 저장 명령이 operation metadata와 모순됩니다.")
            }
        }
    }

    private fun operationStatus(value: String): NaraCollectionRunOperationStatus = enumValue(value, "operation status")

    private fun sourceOperation(value: String?): BidNoticeResultSourceOperation = enumValue(value, "source operation")

    private fun businessType(value: String?): BidType = enumValue(value, "business type")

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
        const val DETAIL = "DETAIL"
        const val PENDING = "PENDING"
        val SUMMARY_OPERATIONS =
            BidNoticeResultSourceOperation.entries
                .filter { it.semanticGroup == BidNoticeResultSemanticGroup.OPENING_SUMMARY }
                .map(BidNoticeResultSourceOperation::name)
    }
}

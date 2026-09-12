package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetsInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraInitialTargetSelectionOrigin
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountCollectionRunTargetsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 자동 재확인 Run의 immutable 대상 snapshot을 jOOQ로 저장하고 조회한다. */
@Repository
class BidNoticeBaseAmountCollectionRunTargetPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountCollectionRunTargetPort {
    override fun findRunByKey(collectionRunKey: String): BidNoticeBaseAmountCollectionRunRecord? {
        val run =
            dsl
                .selectFrom(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.COLLECTION_RUN_KEY.eq(collectionRunKey))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .fetchOne() ?: return null
        val operations =
            dsl
                .selectFrom(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(run.id))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .fetch()
        val baseAmountOperation =
            operations.singleOrNull { it.operation == NaraCollectionRunOperation.BASE_AMOUNT.name }
        return BidNoticeBaseAmountCollectionRunRecord(
            collectionRunId = required(run.id, "자동 재확인 Run ID가 없습니다."),
            collectionRunKey = required(run.collectionRunKey, "자동 재확인 Run key가 없습니다."),
            collectionMode = parseEnum(run.collectionMode, "수집 모드", NaraCollectionMode::valueOf),
            windowStart = required(run.windowStart, "자동 재확인 windowStart가 없습니다."),
            windowEnd = required(run.windowEnd, "자동 재확인 windowEnd가 없습니다."),
            runStatus = parseEnum(run.status, "Run 상태", NaraCollectionRunStatus::valueOf),
            operationStatus =
                baseAmountOperation?.status?.let {
                    parseEnum(it, "BASE_AMOUNT operation 상태", NaraCollectionRunOperationStatus::valueOf)
                },
            operationCount = operations.size,
            targets = findTargets(required(run.id, "자동 재확인 Run ID가 없습니다.")),
        )
    }

    override fun insertTargets(command: BidNoticeBaseAmountCollectionRunTargetsInsertCommand) {
        val inserted =
            dsl
                .batch(
                    command.targets.map { target ->
                        dsl
                            .insertInto(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.COLLECTION_RUN_ID, command.collectionRunId)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.BID_NOTICE_ID, target.bidNoticeId)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.TARGET_TYPE, target.targetType.name)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.BUSINESS_TYPE, target.businessType.name)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SELECTED_NEXT_CHECK_AT, target.selectedNextCheckAt)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SELECTION_ORIGIN, target.selectionOrigin.name)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SELECTED_AT, command.createdAt)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.REQUEST_KEY, target.requestKey)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.CREATED_AT, command.createdAt)
                            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.UPDATED_AT, command.createdAt)
                    },
                ).execute()
        if (inserted.size != command.targets.size || inserted.any { it != 1 }) {
            persistenceError("자동 재확인 Run 대상 snapshot 저장 건수가 올바르지 않습니다.")
        }
    }

    override fun findTargetForUpdate(requestKey: String): BidNoticeBaseAmountCollectionRunOutcomeTargetRecord? =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.REQUEST_KEY.eq(requestKey))
            .forUpdate()
            .fetchOne()
            ?.toOutcomeTarget()

    override fun linkSourcePayload(
        requestKey: String,
        sourcePayloadId: Long,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.REQUEST_KEY.eq(requestKey))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SOURCE_PAYLOAD_ID.isNull)
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.EXTERNAL_FAILURE_EVENT_ID.isNull)
            .execute() == 1

    override fun linkExternalFailureEvent(
        requestKey: String,
        externalFailureEventId: Long,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.EXTERNAL_FAILURE_EVENT_ID, externalFailureEventId)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.REQUEST_KEY.eq(requestKey))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SOURCE_PAYLOAD_ID.isNull)
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.EXTERNAL_FAILURE_EVENT_ID.isNull)
            .execute() == 1

    override fun findOutcomeSummary(collectionRunId: Long): BidNoticeBaseAmountCollectionRunOutcomeSummary? =
        selectOutcomeSummary(collectionRunId)

    override fun lockAndFindOutcomeSummary(collectionRunId: Long): BidNoticeBaseAmountCollectionRunOutcomeSummary? {
        dsl
            .select(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.ID)
            .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.ID)
            .forUpdate()
            .fetch()
        return selectOutcomeSummary(collectionRunId)
    }

    private fun selectOutcomeSummary(collectionRunId: Long): BidNoticeBaseAmountCollectionRunOutcomeSummary? {
        val selectedCount = DSL.count()
        val sourcePayloadCount = DSL.count(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.SOURCE_PAYLOAD_ID)
        val externalFailureCount = DSL.count(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.EXTERNAL_FAILURE_EVENT_ID)
        val record =
            dsl
                .select(selectedCount, sourcePayloadCount, externalFailureCount)
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .fetchOne() ?: return null
        val selected = record[selectedCount].toLong()
        if (selected == 0L) {
            val m = NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
            val markers =
                dsl
                    .selectFrom(m)
                    .where(m.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(m.PHASE.`in`("BASE_AMOUNT", "A_VALUE"))
                    .fetch()
            if (markers.size == 2 &&
                markers.all {
                    it.noticeCount == 0 && it.selectedTargetCount == 0 && it.blockedNoticeCount == 0
                }
            ) {
                return BidNoticeBaseAmountCollectionRunOutcomeSummary(0, 0, 0, initialEmptySelection = true)
            }
            return null
        }
        return BidNoticeBaseAmountCollectionRunOutcomeSummary(
            selectedTargetCount = selected,
            sourcePayloadReceivedTargetCount = record[sourcePayloadCount].toLong(),
            externalCallFailedTargetCount = record[externalFailureCount].toLong(),
        )
    }

    private fun findTargets(collectionRunId: Long): List<BidNoticeBaseAmountCollectionRunTargetRecord> =
        dsl
            .select(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.asterisk(), BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.BID_NOTICE_ID))
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.ID)
            .fetch { record ->
                val target = record.into(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
                target.toResult(
                    required(record[BID_NOTICES.BID_NTCE_NO], "자동 재확인 공고번호가 없습니다."),
                    required(record[BID_NOTICES.BID_NTCE_ORD], "자동 재확인 공고차수가 없습니다."),
                )
            }

    private fun BidNoticeBaseAmountCollectionRunTargetsRecord.toResult(
        bidNtceNo: String,
        bidNtceOrd: String,
    ) = BidNoticeBaseAmountCollectionRunTargetRecord(
        id = required(id, "자동 재확인 snapshot ID가 없습니다."),
        collectionRunId = required(collectionRunId, "자동 재확인 snapshot Run ID가 없습니다."),
        bidNoticeId = required(bidNoticeId, "자동 재확인 snapshot 공고 ID가 없습니다."),
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        targetType = parseEnum(targetType, "자동 재확인 대상 유형", BidNoticeBaseAmountCollectionTargetType::valueOf),
        businessType = parseEnum(businessType, "자동 재확인 업무 유형", BidType::valueOf),
        selectedNextCheckAt = required(selectedNextCheckAt, "자동 재확인 선택 시각이 없습니다."),
        requestKey = required(requestKey, "자동 재확인 requestKey가 없습니다."),
    )

    private fun BidNoticeBaseAmountCollectionRunTargetsRecord.toOutcomeTarget() =
        BidNoticeBaseAmountCollectionRunOutcomeTargetRecord(
            id = required(id, "자동 재확인 snapshot ID가 없습니다."),
            collectionRunId = required(collectionRunId, "자동 재확인 snapshot Run ID가 없습니다."),
            bidNoticeId = required(bidNoticeId, "자동 재확인 snapshot 공고 ID가 없습니다."),
            targetType = parseEnum(targetType, "자동 재확인 대상 유형", BidNoticeBaseAmountCollectionTargetType::valueOf),
            businessType = parseEnum(businessType, "자동 재확인 업무 유형", BidType::valueOf),
            selectedNextCheckAt = selectedNextCheckAt,
            requestKey = required(requestKey, "자동 재확인 requestKey가 없습니다."),
            sourcePayloadId = sourcePayloadId,
            externalFailureEventId = externalFailureEventId,
            selectionOrigin = parseEnum(selectionOrigin, "대상 선택 원인", NaraInitialTargetSelectionOrigin::valueOf),
        )

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun <T> parseEnum(
        value: String?,
        label: String,
        parser: (String) -> T,
    ): T =
        try {
            parser(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

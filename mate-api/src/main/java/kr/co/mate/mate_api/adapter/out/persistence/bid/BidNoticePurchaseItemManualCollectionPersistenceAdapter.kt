package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualNotice
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualStaleRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualTriggerSubmission
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualTriggerStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 구매품목 수동 요청을 row/advisory lock과 token 조건부 갱신으로 저장한다. */
@Repository
class BidNoticePurchaseItemManualCollectionPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticePurchaseItemManualCollectionPort {
    override fun lockIdempotencyKey(idempotencyKey: String) {
        dsl.fetch("select pg_advisory_xact_lock(hashtextextended(?, 2))", idempotencyKey)
    }

    override fun findByIdempotencyKey(idempotencyKey: String): PurchaseItemManualCollectionRecord? =
        findOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))

    override fun lockNotice(bidNoticeId: Long): PurchaseItemManualNotice? =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.SOURCE_VERSION_AT,
            ).from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne { row ->
                PurchaseItemManualNotice(
                    required(row[BID_NOTICES.ID], "공고 ID가 없습니다."),
                    required(row[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
                    required(row[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
                    enumValue(row[BID_NOTICES.BID_TYPE], "공고 업무 유형"),
                    row[BID_NOTICES.SOURCE_VERSION_AT],
                )
            }

    override fun findActive(bidNoticeId: Long): PurchaseItemManualCollectionRecord? =
        findOne(
            BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID
                .eq(bidNoticeId)
                .and(
                    BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.`in`(
                        BidNoticePurchaseItemManualCollectionStatus.PENDING.name,
                        BidNoticePurchaseItemManualCollectionStatus.PROCESSING.name,
                    ),
                ),
        )

    override fun insert(command: PurchaseItemManualCollectionInsertCommand): PurchaseItemManualCollectionRecord {
        val id =
            dsl
                .insertInto(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID, command.manualExecutionId)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID, command.bidNoticeId)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.BUSINESS_TYPE, command.businessType.name)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS, BidNoticePurchaseItemManualCollectionStatus.PENDING.name)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COLLECTION_TARGET_ID, command.collectionTargetId)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL, command.requestedByPrincipal)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID, command.requestedByOperatorId)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.CREATED_AT, command.createdAt)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, command.createdAt)
                .returning(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
                .fetchOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
                ?: persistenceError("구매품목 수동 요청 ID가 없습니다.")
        return findOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(id))
            ?: persistenceError("저장한 구매품목 수동 요청을 조회할 수 없습니다. requestId=$id")
    }

    override fun findTriggerCandidateIds(
        now: OffsetDateTime,
        submittingBefore: OffsetDateTime,
        limit: Int,
    ): List<Long> =
        dsl
            .select(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
            .from(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .where(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PENDING.name))
            .and(triggerAvailableCondition(now, submittingBefore))
            .orderBy(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.CREATED_AT,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID,
            ).limit(limit)
            .fetch { required(it[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID], "수동 요청 ID가 없습니다.") }

    override fun claimTriggerSubmission(
        requestId: Long,
        submissionToken: UUID,
        claimedAt: OffsetDateTime,
        submittingBefore: OffsetDateTime,
    ): PurchaseItemManualTriggerSubmission? =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS,
                BidNoticePurchaseItemManualTriggerStatus.SUBMITTING.name,
            ).set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN, submissionToken)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT, claimedAt)
            .set(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT.plus(1),
            ).set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, claimedAt)
            .where(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PENDING.name))
            .and(triggerAvailableCondition(claimedAt, submittingBefore))
            .returning(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT,
            ).fetchOne { row ->
                PurchaseItemManualTriggerSubmission(
                    required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID], "수동 요청 ID가 없습니다."),
                    required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION], "trigger generation이 없습니다."),
                    required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT], "trigger attempt가 없습니다."),
                    submissionToken,
                )
            }

    override fun markTriggerSubmitted(
        submission: PurchaseItemManualTriggerSubmission,
        submittedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS,
                BidNoticePurchaseItemManualTriggerStatus.SUBMITTED.name,
            ).set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN, null as UUID?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, submittedAt)
            .where(currentSubmissionCondition(submission))
            .execute() == 1

    override fun markTriggerTransientFailure(
        submission: PurchaseItemManualTriggerSubmission,
        nextRetryAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS, BidNoticePurchaseItemManualTriggerStatus.PENDING.name)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN, null as UUID?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT, nextRetryAt)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, updatedAt)
            .where(currentSubmissionCondition(submission))
            .execute() == 1

    override fun markTriggerPermanentFailure(
        submission: PurchaseItemManualTriggerSubmission,
        errorCode: String,
        errorMessage: String,
        failedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS, BidNoticePurchaseItemManualCollectionStatus.FAILED.name)
            .set(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS,
                BidNoticePurchaseItemManualTriggerStatus.PERMANENT_FAILED.name,
            ).set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN, null as UUID?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT, failedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_CODE, errorCode)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_MESSAGE, errorMessage)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, failedAt)
            .where(currentSubmissionCondition(submission))
            .execute() == 1

    override fun claim(
        requestId: Long,
        triggerGeneration: Long,
        token: UUID,
        claimedAt: OffsetDateTime,
    ): PurchaseItemManualCollectionRecord? {
        val id =
            dsl
                .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
                .set(
                    BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS,
                    BidNoticePurchaseItemManualCollectionStatus.PROCESSING.name,
                ).set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN, token)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT, claimedAt)
                .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, claimedAt)
                .where(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
                .and(
                    BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PENDING.name),
                ).and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION.eq(triggerGeneration))
                .and(
                    BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS.eq(
                        BidNoticePurchaseItemManualTriggerStatus.SUBMITTED.name,
                    ),
                ).returning(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
                .fetchOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
                ?: return null
        return findOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(id))
            ?: persistenceError("claim한 구매품목 수동 요청을 조회할 수 없습니다. requestId=$requestId")
    }

    override fun findByIdForUpdate(requestId: Long): PurchaseItemManualCollectionRecord? =
        lockAndFind(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))

    override fun findByRunIdForUpdate(collectionRunId: Long): PurchaseItemManualCollectionRecord? =
        lockAndFind(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID.eq(collectionRunId))

    override fun findStaleProcessing(
        startedBefore: OffsetDateTime,
        limit: Int,
    ): List<PurchaseItemManualStaleRecord> =
        dsl
            .select(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN,
            ).from(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .where(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PROCESSING.name),
            ).and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT.le(startedBefore))
            .orderBy(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID,
            ).limit(limit)
            .fetch {
                PurchaseItemManualStaleRecord(
                    required(it[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID], "stale 수동 요청 ID가 없습니다."),
                    required(it[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN], "stale 수동 요청 token이 없습니다."),
                )
            }

    override fun recoverPending(
        requestId: Long,
        token: UUID,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS, BidNoticePurchaseItemManualCollectionStatus.PENDING.name)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN, null as UUID?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION,
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION.plus(1),
            ).set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT, 0)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS, BidNoticePurchaseItemManualTriggerStatus.PENDING.name)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN, null as UUID?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PROCESSING.name))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN.eq(token))
            .execute() == 1

    override fun complete(command: PurchaseItemManualCollectionCompleteCommand): Boolean =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS, command.status.name)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT, command.completedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, command.completedAt)
            .where(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(command.requestId))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PROCESSING.name))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN.eq(command.processingToken))
            .execute() == 1

    override fun fail(command: PurchaseItemManualCollectionFailCommand): Boolean =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS, BidNoticePurchaseItemManualCollectionStatus.FAILED.name)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT, command.completedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_CODE, command.errorCode)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_MESSAGE, command.errorMessage)
            .set(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, command.completedAt)
            .where(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(command.requestId))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PROCESSING.name))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN.eq(command.processingToken))
            .execute() == 1

    private fun lockAndFind(condition: Condition): PurchaseItemManualCollectionRecord? {
        val id =
            dsl
                .select(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
                .from(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
                .where(condition)
                .forUpdate()
                .fetchOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID)
                ?: return null
        return findOne(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID.eq(id))
    }

    private fun findOne(condition: Condition): PurchaseItemManualCollectionRecord? =
        dsl
            .select(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.asterisk(),
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.DIRECT_REQUEST_KEY,
            ).from(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID))
            .join(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .on(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COLLECTION_TARGET_ID))
            .where(condition)
            .fetchOne(::toRecord)

    private fun toRecord(row: Record) =
        PurchaseItemManualCollectionRecord(
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID], "수동 요청 ID가 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID], "수동 실행 ID가 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY], "멱등 키가 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID], "공고 ID가 없습니다."),
            required(row[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
            required(row[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
            enumValue(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.BUSINESS_TYPE], "업무 유형"),
            enumValue(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS], "수동 요청 상태"),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID], "Run ID가 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COLLECTION_TARGET_ID], "target ID가 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.DIRECT_REQUEST_KEY], "directRequestKey가 없습니다."),
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN],
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT],
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT],
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_CODE],
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_MESSAGE],
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.CREATED_AT], "수동 요청 생성 시각이 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION], "trigger generation이 없습니다."),
            required(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT], "trigger attempt가 없습니다."),
            enumValue(row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS], "trigger 상태"),
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN],
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT],
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT],
            required(
                row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL],
                "수동 요청자 principal이 없습니다.",
            ),
            row[BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID],
        )

    private fun currentSubmissionCondition(submission: PurchaseItemManualTriggerSubmission): Condition =
        BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.ID
            .eq(submission.requestId)
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.STATUS.eq(BidNoticePurchaseItemManualCollectionStatus.PENDING.name))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_GENERATION.eq(submission.triggerGeneration))
            .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_ATTEMPT_COUNT.eq(submission.triggerAttemptCount))
            .and(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS.eq(
                    BidNoticePurchaseItemManualTriggerStatus.SUBMITTING.name,
                ),
            ).and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_TOKEN.eq(submission.submissionToken))

    private fun triggerAvailableCondition(
        now: OffsetDateTime,
        submittingBefore: OffsetDateTime,
    ): Condition =
        BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS
            .eq(BidNoticePurchaseItemManualTriggerStatus.PENDING.name)
            .and(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT
                    .isNull
                    .or(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.NEXT_RETRY_AT.le(now)),
            ).or(
                BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_STATUS
                    .eq(BidNoticePurchaseItemManualTriggerStatus.SUBMITTING.name)
                    .and(BID_NOTICE_PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTS.TRIGGER_SUBMISSION_STARTED_AT.le(submittingBefore)),
            )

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
}

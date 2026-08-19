package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionNotice
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionPendingRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionStaleRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 수동 기초금액/A 요청을 PostgreSQL 잠금과 조건부 갱신으로 저장한다. */
@Repository
class BidNoticeBaseAmountManualCollectionPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountManualCollectionPort {
    override fun lockIdempotencyKey(idempotencyKey: String) {
        dsl.fetch("select pg_advisory_xact_lock(hashtextextended(?, 0))", idempotencyKey)
    }

    override fun lockRequestKey(requestKey: String) {
        dsl.fetch("select pg_advisory_xact_lock(hashtextextended(?, 1))", requestKey)
    }

    override fun findByIdempotencyKey(idempotencyKey: String): BidNoticeBaseAmountManualCollectionRecord? =
        findOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))

    override fun lockActiveNotice(bidNoticeId: Long): BidNoticeBaseAmountManualCollectionNotice? =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_TYPE)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne { record ->
                BidNoticeBaseAmountManualCollectionNotice(
                    bidNoticeId = record[BID_NOTICES.ID] ?: persistenceError("공고 ID가 없습니다."),
                    bidNtceNo = record[BID_NOTICES.BID_NTCE_NO] ?: persistenceError("공고번호가 없습니다."),
                    bidNtceOrd = record[BID_NOTICES.BID_NTCE_ORD] ?: persistenceError("공고차수가 없습니다."),
                    businessType = parseBusinessType(record[BID_NOTICES.BID_TYPE]),
                )
            }

    override fun findActive(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountManualCollectionRecord? =
        findOne(
            BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID
                .eq(bidNoticeId)
                .and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE.eq(targetType.name))
                .and(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.`in`(
                        BidNoticeBaseAmountManualCollectionStatus.PENDING.name,
                        BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                    ),
                ),
        )

    override fun insert(command: BidNoticeBaseAmountManualCollectionInsertCommand): BidNoticeBaseAmountManualCollectionRecord {
        val requestId =
            dsl
                .insertInto(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID, command.manualExecutionId)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID, command.bidNoticeId)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE, command.targetType.name)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BUSINESS_TYPE, command.businessType.name)
                .set(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS,
                    BidNoticeBaseAmountManualCollectionStatus.PENDING.name,
                ).set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUEST_KEY, command.requestKey)
                .set(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL,
                    command.requestedByPrincipal,
                ).set(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID,
                    command.requestedByOperatorId,
                ).set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT, command.createdAt)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, command.createdAt)
                .returning(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID)
                .fetchOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID)
                ?: persistenceError("수동 수집 요청 저장 결과 ID가 없습니다.")
        return findOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
            ?: persistenceError("저장한 수동 수집 요청을 다시 조회할 수 없습니다. requestId=$requestId")
    }

    override fun findPending(limit: Int): List<BidNoticeBaseAmountManualCollectionPendingRecord> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT,
            ).from(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .where(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                    BidNoticeBaseAmountManualCollectionStatus.PENDING.name,
                ),
            ).orderBy(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT.asc(),
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.asc(),
            ).limit(limit)
            .fetch { record ->
                BidNoticeBaseAmountManualCollectionPendingRecord(
                    requestId =
                        record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID]
                            ?: persistenceError("수동 수집 요청 ID가 없습니다."),
                    createdAt =
                        record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT]
                            ?: persistenceError("수동 수집 요청 생성 시각이 없습니다."),
                )
            }

    override fun claim(
        requestId: Long,
        processingToken: UUID,
        claimedAt: OffsetDateTime,
    ): BidNoticeBaseAmountManualCollectionRecord? {
        val claimedId =
            dsl
                .update(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
                .set(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS,
                    BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                ).set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN, processingToken)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT, claimedAt)
                .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, claimedAt)
                .where(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
                .and(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                        BidNoticeBaseAmountManualCollectionStatus.PENDING.name,
                    ),
                ).returning(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID)
                .fetchOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID)
                ?: return null
        return findOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(claimedId))
            ?: persistenceError("처리권을 획득한 수동 수집 요청을 다시 조회할 수 없습니다. requestId=$requestId")
    }

    override fun findByIdForUpdate(requestId: Long): BidNoticeBaseAmountManualCollectionRecord? =
        lockAndFind(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))

    override fun findByProcessingJobIdForUpdate(processingJobId: Long): BidNoticeBaseAmountManualCollectionRecord? =
        lockAndFind(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID.eq(processingJobId))

    override fun linkProcessingJob(
        requestId: Long,
        processingToken: UUID,
        processingJobId: Long,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID, processingJobId)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
            .and(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                    BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                ),
            ).and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN.eq(processingToken))
            .and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID.isNull)
            .execute() == 1

    override fun complete(command: BidNoticeBaseAmountManualCollectionCompleteCommand): Boolean {
        require(
            command.status == BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED ||
                command.status == BidNoticeBaseAmountManualCollectionStatus.NO_DATA,
        ) {
            "수동 수집 성공 확정에는 SUCCEEDED 또는 NO_DATA만 허용합니다."
        }
        return dsl
            .update(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS, command.status.name)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT, command.completedAt)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, command.completedAt)
            .where(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(command.requestId))
            .and(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                    BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                ),
            ).and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID.eq(command.processingJobId))
            .execute() == 1
    }

    override fun fail(command: BidNoticeBaseAmountManualCollectionFailCommand): Boolean {
        val jobCondition =
            if (command.processingJobId == null) {
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID.isNull
            } else {
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID.eq(command.processingJobId)
            }
        return dsl
            .update(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .set(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS,
                BidNoticeBaseAmountManualCollectionStatus.FAILED.name,
            ).set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT, command.completedAt)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_CODE, command.errorCode)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_MESSAGE, command.errorMessage)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, command.completedAt)
            .where(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(command.requestId))
            .and(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                    BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                ),
            ).and(jobCondition)
            .execute() == 1
    }

    override fun findStaleProcessing(
        startedBefore: OffsetDateTime,
        limit: Int,
    ): List<BidNoticeBaseAmountManualCollectionStaleRecord> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN,
            ).from(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .where(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                    BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                ),
            ).and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT.le(startedBefore))
            .orderBy(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT.asc(),
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.asc(),
            ).limit(limit)
            .fetch { record ->
                BidNoticeBaseAmountManualCollectionStaleRecord(
                    requestId =
                        record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID]
                            ?: persistenceError("stale 수동 요청 ID가 없습니다."),
                    processingJobId = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID],
                    processingToken =
                        record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN]
                            ?: persistenceError("stale 수동 요청 token이 없습니다."),
                )
            }

    override fun recoverPending(
        requestId: Long,
        processingToken: UUID,
        updatedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .set(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS,
                BidNoticeBaseAmountManualCollectionStatus.PENDING.name,
            ).set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN, null as UUID?)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
            .and(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(
                    BidNoticeBaseAmountManualCollectionStatus.PROCESSING.name,
                ),
            ).and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN.eq(processingToken))
            .and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID.isNull)
            .execute() == 1

    private fun lockAndFind(condition: Condition): BidNoticeBaseAmountManualCollectionRecord? {
        val requestId =
            dsl
                .select(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID)
                .from(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
                .where(condition)
                .forUpdate()
                .fetchOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID)
                ?: return null
        return findOne(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
            ?: persistenceError("잠근 수동 수집 요청을 다시 조회할 수 없습니다. requestId=$requestId")
    }

    private fun findOne(condition: Condition): BidNoticeBaseAmountManualCollectionRecord? =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BUSINESS_TYPE,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUEST_KEY,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT,
            ).from(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID))
            .where(condition)
            .fetchOne(::toRecord)

    private fun toRecord(record: Record): BidNoticeBaseAmountManualCollectionRecord =
        BidNoticeBaseAmountManualCollectionRecord(
            requestId =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID]
                    ?: persistenceError("수동 수집 요청 ID가 없습니다."),
            manualExecutionId =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID]
                    ?: persistenceError("수동 실행 ID가 없습니다."),
            idempotencyKey =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY]
                    ?: persistenceError("수동 요청 멱등 키가 없습니다."),
            bidNoticeId =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID]
                    ?: persistenceError("수동 요청 공고 ID가 없습니다."),
            bidNtceNo = record[BID_NOTICES.BID_NTCE_NO] ?: persistenceError("수동 요청 공고번호가 없습니다."),
            bidNtceOrd = record[BID_NOTICES.BID_NTCE_ORD] ?: persistenceError("수동 요청 공고차수가 없습니다."),
            targetType =
                parseTargetType(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE]
                        ?: persistenceError("수동 요청 대상 유형이 없습니다."),
                ),
            businessType =
                parseBusinessType(record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BUSINESS_TYPE]),
            status =
                parseStatus(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS]
                        ?: persistenceError("수동 요청 상태가 없습니다."),
                ),
            collectionRunId =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID]
                    ?: persistenceError("수동 요청 Collection Run ID가 없습니다."),
            requestKey =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUEST_KEY]
                    ?: persistenceError("수동 요청 원문 멱등 키가 없습니다."),
            processingJobId = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID],
            processingToken = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_TOKEN],
            processingStartedAt = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT],
            requestedByPrincipal =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL]
                    ?: persistenceError("수동 요청자 principal이 없습니다."),
            requestedByOperatorId = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID],
            createdAt =
                record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT]
                    ?: persistenceError("수동 요청 생성 시각이 없습니다."),
            completedAt = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT],
        )

    private fun parseTargetType(value: String): BidNoticeBaseAmountCollectionTargetType =
        runCatching { BidNoticeBaseAmountCollectionTargetType.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 수동 수집 대상 유형입니다. targetType=$value") }

    private fun parseStatus(value: String): BidNoticeBaseAmountManualCollectionStatus =
        runCatching { BidNoticeBaseAmountManualCollectionStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 수동 수집 상태입니다. status=$value") }

    /** 저장된 업무 유형을 수동 수집 계약의 enum으로 복원한다. */
    private fun parseBusinessType(value: String?): BidType =
        runCatching { BidType.valueOf(value ?: persistenceError("수동 수집 업무 유형이 없습니다.")) }
            .getOrElse { persistenceError("지원하지 않는 수동 수집 업무 유형입니다. businessType=$value") }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

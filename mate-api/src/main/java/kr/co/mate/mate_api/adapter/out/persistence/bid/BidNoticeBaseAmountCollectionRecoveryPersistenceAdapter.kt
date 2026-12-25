package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountFailureEventInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResetCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateUpdateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureEventResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResumeLockResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountCollectionFailureEventsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountCollectionTargetStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 기초금액 자동 재확인 기술 상태와 실패 감사 이력을 jOOQ로 저장한다. */
@Repository
class BidNoticeBaseAmountCollectionRecoveryPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountCollectionRecoveryPort {
    override fun existsAutomaticFailureContext(
        collectionRunId: Long,
        bidNoticeId: Long,
    ): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICES)
                .join(NARA_COLLECTION_RUN_OPERATIONS)
                .on(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.BASE_AMOUNT.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull),
        )

    override fun insertFailureEventIfAbsent(
        command: BidNoticeBaseAmountFailureEventInsertCommand,
    ): BidNoticeBaseAmountCollectionFailureEventResult {
        val inserted =
            dsl
                .insertInto(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.REQUEST_KEY, command.requestKey)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.BID_NOTICE_ID, command.bidNoticeId)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.TARGET_TYPE, command.targetType.name)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.FAILURE_SOURCE, command.failureSource.name)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.PROCESSING_JOB_ID, command.processingJobId)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.ERROR_CODE, command.errorCode)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.ERROR_MESSAGE, command.errorMessage)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.FAILED_AT, command.failedAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.CREATED_AT, command.failedAt)
                .onConflict(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.REQUEST_KEY)
                .doNothing()
                .returning()
                .fetchOne()
        if (inserted != null) {
            return inserted.toResult(duplicate = false)
        }
        return dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.REQUEST_KEY.eq(command.requestKey))
            .fetchOne()
            ?.toResult(duplicate = true)
            ?: persistenceError("중복 기초금액 기술 실패 이력을 조회할 수 없습니다.")
    }

    override fun lockOrCreateTechnicalState(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        createdAt: OffsetDateTime,
    ): BidNoticeBaseAmountTechnicalStateResult {
        dsl
            .insertInto(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID, bidNoticeId)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE, targetType.name)
            .set(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS,
                BidNoticeBaseAmountTechnicalStatus.ACTIVE.name,
            ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT, 0)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CREATED_AT, createdAt)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.UPDATED_AT, createdAt)
            .onConflict(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE,
            ).doNothing()
            .execute()
        return dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name))
            .forUpdate()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("기초금액 기술 상태를 잠글 수 없습니다.")
    }

    override fun findTechnicalState(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountTechnicalStateResult? =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name))
            .fetchOne()
            ?.toResult()

    override fun updateTechnicalState(command: BidNoticeBaseAmountTechnicalStateUpdateCommand) {
        val affected =
            dsl
                .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS, command.technicalStatus.name)
                .set(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT,
                    command.consecutiveFailureCount,
                ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT, command.technicalRetryAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_AT, command.lastFailureAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_CODE, command.lastFailureCode)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_MESSAGE, command.lastFailureMessage)
                .set(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_REQUEST_KEY,
                    command.lastFailureRequestKey,
                ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.NEEDS_REVIEW_AT, command.needsReviewAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.UPDATED_AT, command.updatedAt)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(command.bidNoticeId))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(command.targetType.name))
                .execute()
        if (affected != 1) {
            persistenceError("기초금액 기술 실패 상태 갱신 건수가 올바르지 않습니다. affected=$affected")
        }
    }

    override fun resetTechnicalState(command: BidNoticeBaseAmountTechnicalStateResetCommand) {
        dsl
            .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .set(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS,
                BidNoticeBaseAmountTechnicalStatus.ACTIVE.name,
            ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT, 0)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.NEEDS_REVIEW_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.UPDATED_AT, command.resetAt)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(command.bidNoticeId))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(command.targetType.name))
            .execute()
    }

    override fun findResumeTargetForUpdate(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountTechnicalStateResumeLockResult? {
        val state =
            dsl
                .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(bidNoticeId))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name))
                .forUpdate()
                .fetchOne()
        // 재개가 끝날 때까지 날짜가 정정되지 않도록 공고도 잠근다. 실패 기록과 공개 처리처럼 상태를 먼저, 공고를 나중에 잠근다.
        val notice =
            dsl
                .select(BID_NOTICES.BID_END_DATE, BID_NOTICES.OPEN_DATE)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .forShare()
                .fetchOne()
                ?: return null
        return BidNoticeBaseAmountTechnicalStateResumeLockResult(
            bidNoticeId = bidNoticeId,
            targetType = targetType,
            recheckBaseDate = notice[BID_NOTICES.BID_END_DATE] ?: notice[BID_NOTICES.OPEN_DATE],
            technicalStatus =
                state?.technicalStatus?.let {
                    enumValueOrError(it, "기초금액 기술 상태", BidNoticeBaseAmountTechnicalStatus::valueOf)
                } ?: BidNoticeBaseAmountTechnicalStatus.ACTIVE,
            consecutiveFailureCount = state?.consecutiveFailureCount ?: 0,
        )
    }

    override fun resumeTechnicalState(command: BidNoticeBaseAmountTechnicalStateResumeCommand) {
        val affected =
            dsl
                .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
                .set(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS,
                    BidNoticeBaseAmountTechnicalStatus.ACTIVE.name,
                ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT, 0)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.NEEDS_REVIEW_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_RESUMED_AT, command.resumedAt)
                .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.UPDATED_AT, command.resumedAt)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(command.bidNoticeId))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(command.targetType.name))
                .and(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS.eq(
                        BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW.name,
                    ),
                ).execute()
        if (affected != 1) {
            throw MateException(
                GlobalErrorCode.RESOURCE_CONFLICT,
                "재개할 NEEDS_REVIEW 기초금액 기술 상태가 없습니다.",
            )
        }
    }

    private fun BidNoticeBaseAmountCollectionFailureEventsRecord.toResult(
        duplicate: Boolean,
    ): BidNoticeBaseAmountCollectionFailureEventResult =
        BidNoticeBaseAmountCollectionFailureEventResult(
            id = id ?: persistenceError("기초금액 기술 실패 이력 id가 없습니다."),
            requestKey = requestKey ?: persistenceError("기초금액 기술 실패 requestKey가 없습니다."),
            collectionRunId = collectionRunId ?: persistenceError("기초금액 기술 실패 Run id가 없습니다."),
            bidNoticeId = bidNoticeId ?: persistenceError("기초금액 기술 실패 공고 id가 없습니다."),
            targetType = parseTargetType(targetType),
            failureSource = parseFailureSource(failureSource),
            processingJobId = processingJobId,
            duplicate = duplicate,
        )

    private fun BidNoticeBaseAmountCollectionTargetStatesRecord.toResult(): BidNoticeBaseAmountTechnicalStateResult =
        BidNoticeBaseAmountTechnicalStateResult(
            technicalStatus =
                enumValueOrError(
                    technicalStatus,
                    "기초금액 기술 상태",
                    BidNoticeBaseAmountTechnicalStatus::valueOf,
                ),
            consecutiveFailureCount =
                consecutiveFailureCount ?: persistenceError("기초금액 연속 실패 횟수가 없습니다."),
            technicalRetryAt = technicalRetryAt,
            needsReviewAt = needsReviewAt,
        )

    private fun parseTargetType(value: String?): BidNoticeBaseAmountCollectionTargetType =
        enumValueOrError(value, "기초금액 재확인 대상 유형", BidNoticeBaseAmountCollectionTargetType::valueOf)

    private fun parseFailureSource(value: String?): BidNoticeBaseAmountCollectionFailureSource =
        enumValueOrError(value, "기초금액 실패 출처", BidNoticeBaseAmountCollectionFailureSource::valueOf)

    private fun <T> enumValueOrError(
        value: String?,
        label: String,
        parser: (String) -> T,
    ): T =
        try {
            parser(value ?: persistenceError("$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

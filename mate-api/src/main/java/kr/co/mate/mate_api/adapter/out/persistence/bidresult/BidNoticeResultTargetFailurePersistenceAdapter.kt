package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFailureRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFailureTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureInsertCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 외부 실패 증거와 PENDING target의 terminal outcome을 한 transaction에서 연결한다. */
@Repository
class BidNoticeResultTargetFailurePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeResultTargetFailurePort {
    override fun lockTarget(targetId: Long): BidNoticeResultFailureTargetRecord? =
        dsl
            .selectFrom(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(targetId))
            .forUpdate()
            .fetchOne()
            ?.let { row ->
                BidNoticeResultFailureTargetRecord(
                    required(row.id, "target ID가 없습니다."),
                    required(row.collectionRunId, "target Run ID가 없습니다."),
                    enumValue(row.sourceOperation, "source operation"),
                    enumValue(row.businessType, "business type"),
                    required(row.directRequestKey, "directRequestKey가 없습니다."),
                    required(row.outcome, "target outcome이 없습니다."),
                    row.expectedPayloadCount,
                )
            }

    override fun findFailure(targetId: Long): BidNoticeResultFailureRecord? =
        dsl
            .selectFrom(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS)
            .where(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.TARGET_ID.eq(targetId))
            .fetchOne()
            ?.let { row ->
                BidNoticeResultFailureRecord(
                    required(row.id, "failure ID가 없습니다."),
                    required(row.targetId, "failure target ID가 없습니다."),
                    required(row.directRequestKey, "failure requestKey가 없습니다."),
                    required(row.failedPageNo, "failure pageNo가 없습니다."),
                )
            }

    override fun insertFailure(command: BidNoticeResultFailureInsertCommand): BidNoticeResultFailureRecord {
        val event =
            dsl
                .insertInto(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.TARGET_ID, command.targetId)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.DIRECT_REQUEST_KEY, command.directRequestKey)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.FAILED_PAGE_NO, command.failedPageNo)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.ERROR_TYPE, command.errorType)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.ERROR_CODE, command.errorCode)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.ERROR_MESSAGE, command.errorMessage)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.RETRYABLE, command.retryable)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.FAILED_AT, command.failedAt)
                .set(BID_NOTICE_RESULT_COLLECTION_FAILURE_EVENTS.CREATED_AT, command.failedAt)
                .returning()
                .fetchOne() ?: persistenceError("BID_RESULT 외부 실패 evidence를 저장하지 못했습니다.")
        val changed =
            dsl
                .update(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME, EXTERNAL_FAILED)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.EXTERNAL_FAILURE_EVENT_ID, event.id)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.RESOLVED_AT, command.failedAt)
                .set(BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT, command.failedAt)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(command.targetId))
                .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(PENDING))
                .execute()
        if (changed != 1) persistenceError("BID_RESULT target 외부 실패 전이 건수가 올바르지 않습니다.")
        return BidNoticeResultFailureRecord(
            required(event.id, "failure ID가 없습니다."),
            required(event.targetId, "failure target ID가 없습니다."),
            required(event.directRequestKey, "failure requestKey가 없습니다."),
            required(event.failedPageNo, "failure pageNo가 없습니다."),
        )
    }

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
        const val PENDING = "PENDING"
        const val EXTERNAL_FAILED = "EXTERNAL_FAILED"
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryDiscoveryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SUMMARY_DISCOVERIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** token finalizer transaction에서 정상 summary item이 관측한 result 실행을 durable evidence로 남긴다. */
@Repository
class BidNoticeResultSummaryDiscoveryPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeResultSummaryDiscoveryPort {
    override fun record(command: BidNoticeResultScalarProjectionCommand.OpeningSummary) {
        val source =
            dsl
                .select(
                    BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                    BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION,
                ).from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.eq(command.sourcePayloadId))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetchOne()
                ?: persistenceError("summary discovery의 원문을 찾을 수 없습니다.")
        if (source[BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION] != command.sourceOperation.name) {
            persistenceError("summary discovery의 원문 operation이 projection과 일치하지 않습니다.")
        }
        val resultId =
            dsl
                .select(BID_NOTICE_RESULTS.ID)
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(command.resultKey.bidNoticeId))
                .and(BID_NOTICE_RESULTS.BID_CLSFC_NO.eq(command.resultKey.bidClassificationNo))
                .and(BID_NOTICE_RESULTS.RBID_NO.eq(command.resultKey.rebidNo))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .fetchOne(BID_NOTICE_RESULTS.ID)
                ?: persistenceError("summary discovery의 result 실행을 찾을 수 없습니다.")
        val affected =
            dsl
                .insertInto(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
                .set(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                .set(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_ITEM_INDEX, command.sourceItemIndex)
                .set(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.COLLECTION_RUN_ID, source[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID])
                .set(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_OPERATION, command.sourceOperation.name)
                .set(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_NOTICE_ID, command.resultKey.bidNoticeId)
                .set(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_RESULT_ID, resultId)
                .onConflictDoNothing()
                .execute()
        if (affected == 0) validateExisting(command, resultId)
        if (affected !in 0..1) persistenceError("summary discovery 저장 건수가 올바르지 않습니다.")
    }

    private fun validateExisting(
        command: BidNoticeResultScalarProjectionCommand.OpeningSummary,
        resultId: Long,
    ) {
        val existing =
            dsl
                .selectFrom(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
                .where(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_PAYLOAD_ID.eq(command.sourcePayloadId))
                .and(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.SOURCE_ITEM_INDEX.eq(command.sourceItemIndex))
                .fetchOne()
                ?: persistenceError("충돌한 summary discovery를 다시 읽을 수 없습니다.")
        if (existing.bidNoticeId != command.resultKey.bidNoticeId || existing.bidResultId != resultId) {
            persistenceError("같은 summary source item이 다른 result 실행과 연결됐습니다.")
        }
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetOutcome
import kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultContentFingerprint
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultParticipantStagingRowsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 여러 페이지에서 모은 참가자를 원문 순서로 정렬해 최종 순위를 매기고 해당 결과의 참가자 전체를 교체한다. */
@Component
class BidNoticeResultParticipantWholeSetWriter(
    private val dsl: DSLContext,
    private val fingerprint: BidNoticeResultContentFingerprint,
    private val stateStore: BidNoticeResultWholeSetStateStore,
) {
    /**
     * 모든 참가자 페이지가 준비된 결과 ID에 순위를 부여해 참가자 전체 목록을 저장한다.
     *
     * @param bidResultId 참가자 목록이 속한 공고 결과 ID
     * @param command 수집 대상, 원문 종류와 실제 반영 시각
     * @return 전체 목록 적용 결론. 참가자 목록만으로는 개찰 결과 완료 ID를 만들지 않는다.
     * @throws NaraSourcePayloadJobPermanentException 같은 위치의 참가자가 중복되거나 같은 시각의 내용이 다를 때
     */
    fun finalize(
        bidResultId: Long?,
        command: BidNoticeResultWholeSetFinalizeCommand,
    ): BidNoticeResultWholeSetOutcome {
        val resultId = bidResultId ?: persistenceError("participant target의 result ID가 없습니다.")
        val rows =
            dsl
                .selectFrom(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS)
                .where(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.TARGET_ID.eq(command.targetId))
                .orderBy(
                    BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_PAGE_NO,
                    BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_ITEM_INDEX,
                    BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.ID,
                ).fetch()
        if (rows.isEmpty()) persistenceError("participant staging이 비어 있습니다.")
        if (rows.map { it.sourcePageNo to it.sourceItemIndex }.distinct().size != rows.size) {
            throw NaraSourcePayloadJobPermanentException("participant staging page/item 위치가 중복되었습니다.")
        }
        val version = rows.maxOf { required(it.sourceVersionAt, "participant version이 없습니다.") }
        val hash = fingerprint.create(rows.map(::fingerprintValues))
        val decision = stateStore.apply(resultId, command, version, hash) { replace(resultId, command, rows) }
        return BidNoticeResultWholeSetOutcome(decision)
    }

    private fun replace(
        bidResultId: Long,
        command: BidNoticeResultWholeSetFinalizeCommand,
        rows: List<BidNoticeResultParticipantStagingRowsRecord>,
    ) {
        dsl
            .update(BID_NOTICE_RESULT_PARTICIPANTS)
            .set(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT, command.finalizedAt)
            .set(BID_NOTICE_RESULT_PARTICIPANTS.UPDATED_AT, command.finalizedAt)
            .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.eq(bidResultId))
            .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
            .execute()
        val counts =
            dsl
                .batch(
                    rows.mapIndexed { index, row ->
                        dsl
                            .insertInto(BID_NOTICE_RESULT_PARTICIPANTS)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID, bidResultId)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK, row.openingRank)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_BUSINESS_NO, row.participantBusinessNo)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME, row.participantName)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME, row.participantCeoName)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT, row.bidAmount)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE, row.bidRate)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.BID_AT, row.bidAt)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK, row.resultRemark)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.DRAW_NUMBER_1, row.drawNumber_1)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.DRAW_NUMBER_2, row.drawNumber_2)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.BID_PRICE_EVALUATION_VALUE, row.bidPriceEvaluationValue)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.TECHNICAL_NATURE_EVALUATION_VALUE, row.technicalNatureEvaluationValue)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.TECHNICAL_EVALUATION_VALUE, row.technicalEvaluationValue)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.TOTAL_EVALUATION_AMOUNT_VALUE, row.totalEvaluationAmountValue)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.SOURCE_ROW_ORDER, index + 1)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.LAST_SOURCE_PAYLOAD_ID, row.sourcePayloadId)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.LAST_TARGET_ID, command.targetId)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.SOURCE_OPERATION, command.sourceOperation.name)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.CREATED_AT, command.finalizedAt)
                            .set(BID_NOTICE_RESULT_PARTICIPANTS.UPDATED_AT, command.finalizedAt)
                    },
                ).execute()
        if (counts.size != rows.size || counts.any { it != 1 }) persistenceError("participant 전체 목록을 저장할 수 없습니다.")
    }

    private fun fingerprintValues(row: BidNoticeResultParticipantStagingRowsRecord): List<Any?> =
        listOf(
            row.bidNoticeId,
            row.bidClsfcNo,
            row.rbidNo,
            row.openingRank,
            row.participantBusinessNo,
            row.participantName,
            row.participantCeoName,
            row.bidAmount,
            row.bidRate,
            row.bidAt,
            row.resultRemark,
            row.drawNumber_1,
            row.drawNumber_2,
            row.bidPriceEvaluationValue,
            row.technicalNatureEvaluationValue,
            row.technicalEvaluationValue,
            row.totalEvaluationAmountValue,
        )

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

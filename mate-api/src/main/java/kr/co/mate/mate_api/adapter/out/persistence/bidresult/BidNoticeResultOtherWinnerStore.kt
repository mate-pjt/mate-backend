package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOtherWinnerPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultOtherWinner
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_OTHER_WINNERS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 한 결과에 대표 낙찰자와 함께 낙찰된 나머지 업체를 저장하고 읽는다. */
@Repository
class BidNoticeResultOtherWinnerStore(
    private val dsl: DSLContext,
) : BidNoticeResultOtherWinnerPort {
    override fun replace(
        resultKey: BidNoticeResultExecutionKey,
        winners: List<BidNoticeResultOtherWinner>,
        observedAt: OffsetDateTime,
    ) {
        val bidResultId = findResultId(resultKey)
        val table = BID_NOTICE_RESULT_OTHER_WINNERS
        dsl.deleteFrom(table).where(table.BID_RESULT_ID.eq(bidResultId)).execute()
        winners.forEachIndexed { index, winner ->
            dsl
                .insertInto(table)
                .set(table.BID_RESULT_ID, bidResultId)
                .set(table.WINNER_ORDER, index + 1)
                .set(table.WINNER_NAME, winner.name)
                .set(table.WINNER_BUSINESS_NO, winner.businessNo)
                .set(table.WINNER_CEO_NAME, winner.ceoName)
                .set(table.WINNER_ADDRESS, winner.address)
                .set(table.WINNER_PHONE, winner.phone)
                .set(table.SUCCESSFUL_BID_AMOUNT, winner.successfulBidAmount)
                .set(table.SUCCESSFUL_BID_RATE, winner.successfulBidRate)
                .set(table.SUCCESSFUL_BID_DATE, winner.successfulBidDate)
                .set(table.CREATED_AT, observedAt)
                .execute()
        }
    }

    fun findByResultIds(bidResultIds: Collection<Long>): Map<Long, List<BidNoticeResultSectionReadModel.Winner>> {
        val table = BID_NOTICE_RESULT_OTHER_WINNERS
        return dsl
            .selectFrom(table)
            .where(table.BID_RESULT_ID.`in`(bidResultIds))
            .orderBy(table.BID_RESULT_ID, table.WINNER_ORDER)
            .fetch()
            .groupBy({ requireNotNull(it.bidResultId) }) {
                BidNoticeResultSectionReadModel.Winner(
                    companyName = requireNotNull(it.winnerName),
                    businessNo = requireNotNull(it.winnerBusinessNo),
                    ceoName = it.winnerCeoName,
                    address = it.winnerAddress,
                    phone = it.winnerPhone,
                    successfulBidAmount = it.successfulBidAmount,
                    successfulBidRate = it.successfulBidRate,
                    successfulBidDate = it.successfulBidDate,
                )
            }
    }

    private fun findResultId(key: BidNoticeResultExecutionKey): Long =
        dsl
            .select(BID_NOTICE_RESULTS.ID)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(key.bidNoticeId))
            .and(BID_NOTICE_RESULTS.BID_CLSFC_NO.eq(key.bidClassificationNo))
            .and(BID_NOTICE_RESULTS.RBID_NO.eq(key.rebidNo))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .fetchOne(BID_NOTICE_RESULTS.ID)
            ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "낙찰자를 저장할 BID_RESULT 실행이 없습니다.")
}

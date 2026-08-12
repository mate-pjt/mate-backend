package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizedItem

/** 의미 그룹별 item 타입을 nullable 만능 DTO 없이 prepared collection으로 묶는다. */
object BidNoticeResultPreparedItemsFactory {
    fun create(
        semanticGroup: BidNoticeResultSemanticGroup,
        items: List<NaraBidResultNormalizedItem>,
    ): BidNoticeResultPreparedItems =
        when (semanticGroup) {
            BidNoticeResultSemanticGroup.OPENING_SUMMARY ->
                BidNoticeResultPreparedItems.OpeningSummaries(items.requireType())

            BidNoticeResultSemanticGroup.PARTICIPANT ->
                BidNoticeResultPreparedItems.Participants(items.requireType())

            BidNoticeResultSemanticGroup.FINAL_AWARD ->
                BidNoticeResultPreparedItems.FinalAwards(items.requireType())

            BidNoticeResultSemanticGroup.FAILING ->
                BidNoticeResultPreparedItems.Failures(items.requireType())

            BidNoticeResultSemanticGroup.REBID ->
                BidNoticeResultPreparedItems.Rebids(items.requireType())

            BidNoticeResultSemanticGroup.RESERVE_PRICE ->
                BidNoticeResultPreparedItems.ReservePrices(items.requireType())
        }

    private inline fun <reified T : NaraBidResultNormalizedItem> List<NaraBidResultNormalizedItem>.requireType(): List<T> =
        map { item ->
            require(item is T) { "정규화 item 타입이 의미 그룹과 다릅니다. type=${item::class.simpleName}" }
            item
        }
}

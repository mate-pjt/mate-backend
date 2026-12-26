package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.ReservePrice
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import java.math.BigDecimal

/** 개찰 분석 서비스 테스트가 함께 쓰는 개찰. 예정가격 후보는 1억 원(1,001가지)과 1억 100만 원(364가지)이고 실제로는 뒤의 가격이 뽑혔다. */
internal object BidOpeningSample {
    val QUERY = BidOpeningQuery(bidNoticeId = 7, bidResultId = 8)

    val SOURCE =
        BidOpeningSourceReadModel(
            lowerLimitRate = BigDecimal("90"),
            baseAmount = BigDecimal("100000000"),
            plannedPrice = BigDecimal("101000000"),
            aValue = BigDecimal.ZERO,
            baseConstructionCost = null,
            plannedConstructionCost = null,
            reservePrices = reservePrices(List(14) { BigDecimal("100000000") } + BigDecimal("104000000")),
            participants =
                listOf(
                    Participant(null, "너무 낮음", null, BigDecimal("80000000"), "낙찰하한선 미달"),
                    Participant(null, "가", null, BigDecimal("90000000"), "낙찰하한선 미달"),
                    Participant(1, "나", "대표", BigDecimal("90900000"), "정상", bidderId = 11),
                    Participant(2, "다", "대표", BigDecimal("95000000"), "정상"),
                ),
        )

    /** 12~15번이 뽑혔다고 표시한 예비가격 15개를 만든다. */
    fun reservePrices(prices: List<BigDecimal>): List<ReservePrice> =
        prices.mapIndexed { index, price -> ReservePrice(number = index + 1, price = price, isDrawn = index >= 11, drawCount = index) }

    fun reader(
        source: BidOpeningSourceReadModel?,
        isPublished: Boolean = true,
    ) = BidOpeningAnalysisReader(
        sourcePort = BidOpeningSourcePort { _, _ -> source },
        publicationGuard = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { isPublished }),
    )
}

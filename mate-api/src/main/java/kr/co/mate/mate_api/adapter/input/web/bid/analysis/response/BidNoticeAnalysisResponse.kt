package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisResult
import java.math.BigDecimal

/** 공고 하나에 덧붙일 분석이다. 보여 줄 값이 없으면 null이다. */
data class BidNoticeAnalysisResponse(
    val bidNoticeId: Long,
    val forecast: Forecast?,
    val myCompanyResult: Standing?,
) {
    data class Forecast(
        val bidAmount: BigDecimal,
        val result: Standing?,
    )

    data class Standing(
        val position: BidAmountPosition,
        val openingRank: Int?,
        val belowMinimumOrder: Int?,
        val sameAmountCompanyCount: Int,
    )
}

/**
 * 공고 하나의 분석을 HTTP 응답으로 옮긴다.
 *
 * @receiver AI 투찰가와 소속 회사의 결과
 * @return 같은 값을 담은 응답
 */
fun BidNoticeAnalysisResult.toResponse() =
    BidNoticeAnalysisResponse(
        bidNoticeId = bidNoticeId,
        forecast = forecast?.let { BidNoticeAnalysisResponse.Forecast(it.bidAmount, it.result?.toStanding()) },
        myCompanyResult = myCompanyResult?.toStanding(),
    )

private fun BidNoticeAnalysisResult.Standing.toStanding() =
    BidNoticeAnalysisResponse.Standing(position, openingRank, belowMinimumOrder, sameAmountCompanyCount)

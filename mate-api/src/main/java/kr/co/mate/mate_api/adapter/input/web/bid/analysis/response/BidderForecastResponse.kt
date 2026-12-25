package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult
import java.math.BigDecimal

/** 업체가 참여한 개찰 하나에 AI 투찰가를 한 곳 더 넣었을 때의 결과다. */
data class BidderForecastResponse(
    val rate: BigDecimal,
    val position: BidAmountPosition,
    val openingRank: Int?,
    val sameAmountCompanyCount: Int,
)

/**
 * AI 투찰가가 놓인 자리를 HTTP 응답으로 옮긴다.
 *
 * @receiver 같은 개찰에 AI 투찰가를 한 곳 더 넣었을 때의 결과
 * @return 흐름 그래프와 공고별 목록이 함께 쓰는 응답
 */
fun BidderBidResult.Forecast.toResponse() = BidderForecastResponse(rate, position, openingRank, sameAmountCompanyCount)

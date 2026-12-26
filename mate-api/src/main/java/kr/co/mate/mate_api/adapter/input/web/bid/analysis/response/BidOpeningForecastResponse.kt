package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

/** 끝난 개찰에 AI 투찰가를 한 곳 더 넣어 본 결과다. 넣어 본 적이 없으면 forecast가 null이다. */
data class BidOpeningForecastResponse(
    val forecast: BidAmountOutcomeResponse?,
)

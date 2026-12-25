package kr.co.mate.mate_api.application.port.out.bid.analysis.command

import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import java.time.OffsetDateTime

/** 공고 하나의 예측을 저장하라는 요청이다. */
class BidForecastSaveCommand(
    val bidNoticeId: Long,
    /** 예측할 때 본 예비가격 범위. ±2%면 2, ±3%면 3 */
    val reservePriceRange: Int,
    val forecast: RateForecast,
    val generatedAt: OffsetDateTime,
)

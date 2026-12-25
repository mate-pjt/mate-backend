package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import java.time.OffsetDateTime

/** 투찰이 끝나기 전에 만들어 둔 예측을 읽는다. */
fun interface BidForecastReadPort {
    /**
     * 여러 공고의 예측을 한 번에 읽는다.
     *
     * @param bidNoticeIds 공고 ID
     * @return 공고 ID마다의 예측. 아직 예측하지 않았거나, 개찰이 끝난 뒤에야 채웠거나, 취소되거나 새 차수로 바뀐 공고는 빠진다.
     */
    fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidForecastReadModel>
}

/** 공고 하나의 저장된 예측이다. */
class BidForecastReadModel(
    /** 예측할 때 본 예비가격 범위. ±2%면 2, ±3%면 3 */
    val reservePriceRange: Int,
    val forecast: RateForecast,
    val generatedAt: OffsetDateTime,
)

package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListItemResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** AI 투찰가가 나온 공고 한 쪽이다. */
data class BidForecastListResponse(
    val notices: List<Notice>,
    val page: Int,
    val size: Int,
    val totalElements: Int,
    val totalPages: Int,
    val hasNext: Boolean,
) {
    data class Notice(
        val bidNoticeId: Long,
        val noticeName: String,
        val bidType: BidType,
        val agencyName: String?,
        val closesAt: OffsetDateTime,
        val forecast: Forecast?,
    )

    data class Forecast(
        val baseAmount: BigDecimal,
        val recommended: BidForecastResponse.Bid,
        val expectedCompanyCount: Int,
        val expectedCompanyCountLow: Int,
        val expectedCompanyCountHigh: Int,
    )
}

/**
 * 예측이 있는 공고 한 쪽을 HTTP 응답으로 옮긴다.
 *
 * @receiver 요청한 순서로 자른 공고
 * @return 같은 값을 담은 응답
 */
fun BidOpeningPageResult<BidForecastListItemResult>.toForecastListResponse() =
    BidForecastListResponse(items.map { it.toNotice() }, page, size, totalElements, totalPages, hasNext)

private fun BidForecastListItemResult.toNotice() =
    BidForecastListResponse.Notice(bidNoticeId, noticeName, bidType, agencyName, closesAt, forecast?.toForecast())

private fun BidForecastListItemResult.Forecast.toForecast() =
    BidForecastListResponse.Forecast(
        baseAmount = baseAmount,
        recommended = recommended.toBid(),
        expectedCompanyCount = expectedCompanyCount,
        expectedCompanyCountLow = expectedCompanyCountLow,
        expectedCompanyCountHigh = expectedCompanyCountHigh,
    )

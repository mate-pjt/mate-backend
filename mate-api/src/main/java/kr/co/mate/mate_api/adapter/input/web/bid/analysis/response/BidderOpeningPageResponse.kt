package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningResult
import java.math.BigDecimal
import java.time.LocalDate

/** 한 업체가 참여한 개찰을 최근 것부터 자른 한 쪽이다. */
data class BidderOpeningPageResponse(
    val openings: List<Opening>,
    val page: Int,
    val size: Int,
    val totalElements: Int,
    val totalPages: Int,
    val hasNext: Boolean,
) {
    data class Opening(
        val bidNoticeId: Long,
        val openedOn: LocalDate,
        val noticeName: String,
        val agencyName: String,
        val companyCount: Int,
        val plannedPriceRate: BigDecimal,
        val bidRate: BigDecimal,
        val bidAmount: BigDecimal?,
        val position: BidAmountPosition,
        val openingRank: Int?,
        val belowMinimumOrder: Int?,
        val firstPlaceProbability: BigDecimal,
        val averageMultiple: BigDecimal,
        val forecast: BidderForecastResponse?,
    )
}

/**
 * 투찰 한 쪽을 HTTP 응답으로 옮긴다.
 *
 * @receiver 최근 개찰부터 자른 투찰
 * @return 사업자번호가 없는 응답
 */
fun BidOpeningPageResult<BidderOpeningResult>.toBidderOpeningPageResponse() =
    BidderOpeningPageResponse(items.map { it.toResponse() }, page, size, totalElements, totalPages, hasNext)

private fun BidderOpeningResult.toResponse() =
    BidderOpeningPageResponse.Opening(
        bidNoticeId = bid.bidNoticeId,
        openedOn = bid.openedOn,
        noticeName = bid.noticeName,
        agencyName = agencyName,
        companyCount = companyCount,
        plannedPriceRate = bid.plannedPriceRate,
        bidRate = bid.bidRate,
        bidAmount = bidAmount,
        position = bid.position,
        openingRank = bid.openingRank,
        belowMinimumOrder = belowMinimumOrder,
        firstPlaceProbability = firstPlaceProbability,
        averageMultiple = averageMultiple,
        forecast = bid.forecast?.toResponse(),
    )

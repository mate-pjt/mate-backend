package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult
import java.math.BigDecimal
import java.time.LocalDate

/** 한 업체가 여러 개찰에서 거둔 성적이다. 비율(share)은 0부터 1까지, 사정률(rate)은 %다. */
data class BidderPerformanceResponse(
    val bidder: Bidder?,
    val from: LocalDate,
    val to: LocalDate,
    val summary: Summary?,
    val rateBands: List<RateBand>,
    val history: List<Bid>,
    val agencies: List<Agency>,
) {
    data class Bidder(
        val companyName: String,
        val mainRegion: String?,
    )

    data class Summary(
        val openingCount: Int,
        val excludedOpeningCount: Int,
        val firstPlaceCount: Int,
        val expectedFirstPlaceCount: BigDecimal,
        val averageFirstPlaceCount: BigDecimal,
        val averageMultiple: BigDecimal,
        val belowMinimumCount: Int,
        val medianCompanyCount: Int,
    )

    data class RateBand(
        val fromRate: BigDecimal?,
        val toRate: BigDecimal?,
        val bidCount: Int,
        val companyShare: BigDecimal,
        val averageMultiple: BigDecimal?,
        val belowMinimumCount: Int,
    )

    data class Bid(
        val bidNoticeId: Long,
        val openedOn: LocalDate,
        val noticeName: String,
        val plannedPriceRate: BigDecimal,
        val bidRate: BigDecimal,
        val position: BidAmountPosition,
        val openingRank: Int?,
    )

    data class Agency(
        val agencyId: Int,
        val agencyName: String,
        val bidCount: Int,
        val firstPlaceCount: Int,
        val averageMultiple: BigDecimal,
    )
}

/**
 * 모은 성적을 HTTP 응답으로 옮긴다.
 *
 * @receiver 한 업체의 성적
 * @return 사업자번호가 없는 응답
 */
fun BidderPerformanceResult.toResponse() =
    BidderPerformanceResponse(
        bidder = bidder?.let { BidderPerformanceResponse.Bidder(it.companyName, it.mainRegion) },
        from = from,
        to = to,
        summary = summary?.toResponse(),
        rateBands =
            rateBands.map {
                BidderPerformanceResponse.RateBand(
                    it.fromRate,
                    it.toRate,
                    it.bidCount,
                    it.companyShare,
                    it.averageMultiple,
                    it.belowMinimumCount,
                )
            },
        history = history.map { it.toResponse() },
        agencies =
            agencies.map {
                BidderPerformanceResponse.Agency(it.agencyId, it.agencyName, it.bidCount, it.firstPlaceCount, it.averageMultiple)
            },
    )

private fun BidderPerformanceResult.Summary.toResponse() =
    BidderPerformanceResponse.Summary(
        openingCount = openingCount,
        excludedOpeningCount = excludedOpeningCount,
        firstPlaceCount = firstPlaceCount,
        expectedFirstPlaceCount = expectedFirstPlaceCount,
        averageFirstPlaceCount = averageFirstPlaceCount,
        averageMultiple = averageMultiple,
        belowMinimumCount = belowMinimumCount,
        medianCompanyCount = medianCompanyCount,
    )

private fun BidderBidResult.toResponse() =
    BidderPerformanceResponse.Bid(
        bidNoticeId = bidNoticeId,
        openedOn = openedOn,
        noticeName = noticeName,
        plannedPriceRate = plannedPriceRate,
        bidRate = bidRate,
        position = position,
        openingRank = openingRank,
    )

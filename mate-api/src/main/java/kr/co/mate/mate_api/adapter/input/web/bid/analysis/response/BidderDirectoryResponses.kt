package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchResult
import java.math.BigDecimal
import java.time.LocalDate

/** 1순위에 유리한 금액을 꾸준히 넣은 업체 순위다. */
data class BidderRankingResponse(
    val from: LocalDate,
    val to: LocalDate,
    val minimumBidCount: Int,
    val bidders: List<Bidder>,
) {
    data class Bidder(
        val rank: Int,
        val bidderId: Int,
        val companyName: String,
        val mainRegion: String?,
        val bidCount: Int,
        val firstPlaceCount: Int,
        val expectedFirstPlaceCount: BigDecimal,
        val averageFirstPlaceCount: BigDecimal,
        val averageMultiple: BigDecimal,
    )
}

/** 검색으로 찾은 업체다. 사업자번호는 넣지 않는다. */
data class BidderSearchResponse(
    val bidderId: Int,
    val companyName: String,
    val mainRegion: String?,
    val bidCount: Int,
)

/**
 * 순위를 HTTP 응답으로 옮긴다.
 *
 * @receiver 만들어 둔 순위
 * @return 사업자번호가 없는 응답
 */
fun BidderRankingResult.toResponse() =
    BidderRankingResponse(
        from = from,
        to = to,
        minimumBidCount = minimumBidCount,
        bidders =
            bidders.map {
                BidderRankingResponse.Bidder(
                    rank = it.rank,
                    bidderId = it.bidderId,
                    companyName = it.companyName,
                    mainRegion = it.mainRegion,
                    bidCount = it.bidCount,
                    firstPlaceCount = it.firstPlaceCount,
                    expectedFirstPlaceCount = it.expectedFirstPlaceCount,
                    averageFirstPlaceCount = it.averageFirstPlaceCount,
                    averageMultiple = it.averageMultiple,
                )
            },
    )

/**
 * 찾은 업체를 HTTP 응답으로 옮긴다.
 *
 * @receiver 검색으로 찾은 업체
 * @return 사업자번호가 없는 응답
 */
fun BidderSearchResult.toResponse() = BidderSearchResponse(bidderId, companyName, mainRegion, bidCount)

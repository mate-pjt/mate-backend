package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 계산해 둔 개찰에서 한 업체의 투찰을 모아 성적을 만든다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidderPerformanceQueryService(
    private val bids: BidderBidReadPort,
    private val myCompany: MyCompanyBidderReader,
    private val clock: Clock,
) : BidderPerformanceQueryUseCase {
    override fun getMyCompanyPerformance(
        accountId: Long,
        period: BidAnalysisPeriodQuery,
    ): BidderPerformanceResult {
        val filter = period.toFilter(clock)
        val mine = myCompany.find(accountId)
        return performanceOf(mine?.let { BidderPerformanceResult.Bidder(it.companyName, it.bidder?.regionName) }, mine?.bidder, filter)
    }

    override fun getBidderPerformance(
        bidderId: Int,
        period: BidAnalysisPeriodQuery,
    ): BidderPerformanceResult {
        val filter = period.toFilter(clock)
        val bidder = bids.requireBidder(bidderId)
        return performanceOf(BidderPerformanceResult.Bidder(bidder.companyName, bidder.regionName), bidder, filter)
    }

    private fun performanceOf(
        shownBidder: BidderPerformanceResult.Bidder?,
        bidder: BidderReadModel?,
        filter: BidOpeningFilter,
    ): BidderPerformanceResult {
        val (from, to) = bids.findPeriod(filter).toDates(filter, clock)
        val found = bidder?.let { bids.findBids(it.bidderId, filter) }.orEmpty()
        val calculated = CalculatedBid.from(found)
        if (bidder == null || calculated.isEmpty()) {
            return BidderPerformanceResult(shownBidder, from, to, null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }
        val statistics = BidderBidStatistics(calculated)
        return BidderPerformanceResult(
            bidder = shownBidder,
            from = from,
            to = to,
            summary = statistics.summary(excludedOpeningCount = found.size - calculated.size),
            rateZones = statistics.rateZones(),
            rateBands = statistics.rateBands(bids.countBidsByRateBand(bidder.bidderId, filter, BidderBidStatistics.BAND_EDGES)),
            history = calculated.takeLast(HISTORY_SIZE).map { it.toBidResult() },
            agencies = statistics.agencies(),
            rivals =
                bids.findRivals(bidder.bidderId, filter, RIVAL_COUNT).map {
                    BidderPerformanceResult.Rival(it.bidderId, it.companyName, it.metCount, it.aheadCount)
                },
        )
    }

    private companion object {
        const val HISTORY_SIZE = 100
        const val RIVAL_COUNT = 5
    }
}

internal fun BidderBidReadPort.requireBidder(bidderId: Int): BidderReadModel {
    if (bidderId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "업체 ID는 양수여야 합니다.")
    return findBidder(bidderId) ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "업체를 찾을 수 없습니다. id=$bidderId")
}

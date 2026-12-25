package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingUseCase
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingTable
import kr.co.mate.mate_api.application.port.out.bid.analysis.RankedBidderReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Service
import java.time.Clock

/** 업체 순위를 미리 만들어 두고 화면에는 만들어 둔 것만 보여 준다. */
@Service
class BidderRankingService(
    private val rankings: BidderRankingPort,
    private val clock: Clock,
) : BidderRankingUseCase {
    override fun getRanking(period: BidAnalysisPeriodQuery): BidderRankingResult {
        val filter = period.toFilter(clock)
        val bidders = rankings.find(BidderRankingTable(period.months, period.bidType))
        val (from, to) = bidders.firstOrNull()?.period.toDates(filter, clock)
        return BidderRankingResult(from, to, MINIMUM_BID_COUNT, bidders.map { it.toResult() })
    }

    override fun refresh() {
        for (months in BID_ANALYSIS_MONTHS) {
            for (bidType in BidType.entries + null) {
                val openedFrom = BidAnalysisPeriodQuery(months, bidType).toFilter(clock).openedFrom
                rankings.replace(BidderRankingTable(months, bidType), openedFrom, MINIMUM_BID_COUNT, RANKING_SIZE)
            }
        }
    }

    private fun RankedBidderReadModel.toResult() =
        BidderRankingResult.Bidder(
            rank = rank,
            bidderId = bidder.bidderId,
            companyName = bidder.companyName,
            mainRegion = bidder.regionName,
            bidCount = bidCount,
            firstPlaceCount = firstPlaceCount,
            expectedFirstPlaceCount = expectedFirstPlaceCount.rounded(COUNT_SCALE),
            averageFirstPlaceCount = averageFirstPlaceCount.rounded(COUNT_SCALE),
            averageMultiple = (expectedFirstPlaceCount / averageFirstPlaceCount).rounded(MULTIPLE_SCALE),
        )

    private companion object {
        /** 투찰 한 번의 배율은 0과 몇 배 사이를 크게 오간다. 백 번을 모아야 평균의 오차가 0.15배 안팎으로 줄어 순위를 비교할 만하다. */
        const val MINIMUM_BID_COUNT = 100
        const val RANKING_SIZE = 100
        const val COUNT_SCALE = 4
        const val MULTIPLE_SCALE = 2
    }
}

package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.domain.bidanalysis.BidAmountOutcome
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock

/** 계산해 둔 개찰에서 한 업체의 투찰을 최근 것부터 한 쪽씩 자른다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidderOpeningQueryService(
    private val bids: BidderBidReadPort,
    private val myCompany: MyCompanyBidderReader,
    private val clock: Clock,
) : BidderOpeningQueryUseCase {
    override fun getMyCompanyOpenings(
        accountId: Long,
        query: BidderOpeningPageQuery,
    ): BidOpeningPageResult<BidderOpeningResult> = openingsOf(query) { myCompany.find(accountId)?.bidder }

    override fun getBidderOpenings(
        bidderId: Int,
        query: BidderOpeningPageQuery,
    ): BidOpeningPageResult<BidderOpeningResult> = openingsOf(query) { bids.requireBidder(bidderId) }

    /** 쪽과 기간이 맞는지 본 다음에 업체를 찾는다. */
    private fun openingsOf(
        query: BidderOpeningPageQuery,
        findBidder: () -> BidderReadModel?,
    ): BidOpeningPageResult<BidderOpeningResult> {
        requirePage(query.page, query.size)
        val filter = query.period.toFilter(clock)
        val bidderId = findBidder()?.bidderId ?: return emptyList<BidderOpeningResult>().toPage(query.page, query.size)
        val page =
            CalculatedBid
                .from(bids.findBids(bidderId, filter))
                .asReversed()
                .filter { !query.isFirstPlaceOnly || it.mine.isFirstPlace() }
                .toPage(query.page, query.size)
        val amounts = bids.findBidAmounts(bidderId, page.items.map { it.opening.bidResultId })
        return page.map { it.toOpeningResult(amounts[it.opening.bidResultId]) }
    }

    private fun CalculatedBid.toOpeningResult(bidAmount: BigDecimal?): BidderOpeningResult {
        val outcome = BidAmountOutcome(mine.combinationCount, mine.sameAmountCompanyCount)
        return BidderOpeningResult(
            bid = toBidResult(),
            agencyName = opening.agencyName,
            companyCount = opening.companyCount,
            bidAmount = bidAmount,
            belowMinimumOrder = mine.belowMinimumOrder,
            firstPlaceProbability = outcome.firstPlaceProbability,
            averageMultiple = outcome.averageMultiple(opening.companyCount),
        )
    }
}

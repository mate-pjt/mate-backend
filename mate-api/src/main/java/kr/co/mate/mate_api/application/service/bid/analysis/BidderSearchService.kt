package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchUseCase
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 검색어가 사업자번호면 그 업체 하나를, 아니면 상호가 비슷한 업체를 찾는다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidderSearchService(
    private val bids: BidderBidReadPort,
    private val clock: Clock,
) : BidderSearchUseCase {
    override fun search(keyword: String): List<BidderSearchResult> {
        val name = keyword.trim()
        if (name.length !in KEYWORD_LENGTH) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "keyword는 ${KEYWORD_LENGTH.first}자 이상 ${KEYWORD_LENGTH.last}자 이하여야 합니다.",
            )
        }
        val businessNumber = name.replace("-", "").takeIf { it.matches(BUSINESS_NUMBER) }
        val bidders =
            if (businessNumber != null) {
                listOfNotNull(bids.findBidderByBusinessNumber(businessNumber))
            } else {
                bids.findBiddersByName(name, SEARCH_SIZE)
            }
        val filter = BidAnalysisPeriodQuery(COUNTED_MONTHS, bidType = null).toFilter(clock)
        val bidCounts = bids.countBids(bidders.map { it.bidderId }, filter)
        return bidders.map { BidderSearchResult(it.bidderId, it.companyName, it.regionName, bidCounts[it.bidderId] ?: 0) }
    }

    private companion object {
        const val SEARCH_SIZE = 10
        const val COUNTED_MONTHS = 12
        private val KEYWORD_LENGTH = 2..50
        private val BUSINESS_NUMBER = Regex("[0-9]{10}")
    }
}

package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.BELOW_MINIMUM
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.ELIGIBLE
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult.Forecast
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningPageQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadModel
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.ACCOUNT_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.BIDDER_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.CLOCK
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.FakeBids
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.WITHOUT_AMOUNT
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.bid
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.standing
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate

class BidderOpeningQueryServiceTest {
    @Test
    fun `최근 개찰부터 한 쪽씩 자르고 실제로 낸 금액과 AI 투찰가 결과를 붙인다`() {
        val missed = standing(rate = "98.9999", BELOW_MINIMUM, openingRank = null, combinationCount = 1001, sameAmountCompanyCount = 2)
        val forecast = standing(rate = "100.125", openingRank = 3, sameAmountCompanyCount = 2)
        val bids = listOf(bid(1), bid(2, mine = null), bid(WITHOUT_AMOUNT), bid(100, missed, forecast = forecast))

        val first = service(bids).getBidderOpenings(BIDDER_ID, query(size = 2))
        val last = service(bids).getBidderOpenings(BIDDER_ID, query(page = 1, size = 2))

        assertThat(first.items.map { it.bid.bidNoticeId }).containsExactly(1100, 1099)
        assertThat(first.totalElements).isEqualTo(3)
        assertThat(first.totalPages).isEqualTo(2)
        assertThat(first.hasNext).isTrue()
        assertThat(last.items.map { it.bid.bidNoticeId }).containsExactly(1001)
        val opening = first.items.first()
        assertThat(opening.bid.openedOn).isEqualTo(LocalDate.parse("2027-03-11"))
        assertThat(opening.agencyName).isEqualTo("기관 1")
        assertThat(opening.companyCount).isEqualTo(4)
        assertThat(opening.bidAmount).isEqualTo(BigDecimal("100000000"))
        assertThat(opening.belowMinimumOrder).isEqualTo(1)
        assertThat(opening.firstPlaceProbability).isEqualTo(BigDecimal("0.366667"))
        assertThat(opening.averageMultiple).isEqualTo(BigDecimal("1.47"))
        assertThat(opening.bid.forecast).isEqualTo(Forecast(BigDecimal("100.1250"), ELIGIBLE, 3, sameAmountCompanyCount = 2))
        val withoutAmount = first.items.last()
        assertThat(withoutAmount.bidAmount).isNull()
        assertThat(withoutAmount.bid.forecast).isNull()
    }

    @Test
    fun `1순위였던 개찰만 고를 수 있고 마지막 쪽을 넘으면 비어 있다`() {
        val bids = listOf(bid(1, standing(openingRank = 1)), bid(2), bid(3, standing(openingRank = 1)))

        val firstPlaces = service(bids).getMyCompanyOpenings(ACCOUNT_ID, query(isFirstPlaceOnly = true))
        val beyond = service(bids).getMyCompanyOpenings(ACCOUNT_ID, query(page = Int.MAX_VALUE, size = 100))

        assertThat(firstPlaces.items.map { it.bid.bidNoticeId }).containsExactly(1003, 1001)
        assertThat(beyond.items).isEmpty()
        assertThat(beyond.totalElements).isEqualTo(3)
    }

    @Test
    fun `소속된 회사가 없거나 투찰한 적이 없으면 빈 쪽이다`() {
        val noCompany = service(listOf(bid(1)), hasMembership = false).getMyCompanyOpenings(ACCOUNT_ID, query())
        val noBids = service(hasBidder = false).getMyCompanyOpenings(ACCOUNT_ID, query())

        assertThat(listOf(noCompany.totalElements, noBids.totalElements)).containsOnly(0)
        assertThat(noCompany.hasNext).isFalse()
    }

    @Test
    fun `잘못된 쪽과 기간, 양수가 아닌 업체 ID는 자료를 읽기 전에 거절하고, 없는 업체는 찾을 수 없다고 알린다`() {
        val bids = FakeBids()
        val service = service(bids)
        val wrongQueries = listOf(query(page = -1), query(size = 0), query(size = 101), query(months = 1))
        val calls =
            wrongQueries.flatMap {
                listOf({ service.getMyCompanyOpenings(ACCOUNT_ID, it) }, { service.getBidderOpenings(UNKNOWN_BIDDER_ID, it) })
            } + { service.getBidderOpenings(bidderId = 0, query()) }

        assertThat(calls.map { assertThrows<MateException> { it() }.errorCode }).containsOnly(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(bids.hasLookedUpBidder).isFalse()
        val unknown = assertThrows<MateException> { service.getBidderOpenings(UNKNOWN_BIDDER_ID, query()) }
        assertThat(unknown.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun service(
        bids: List<BidderBidReadModel> = emptyList(),
        hasMembership: Boolean = true,
        hasBidder: Boolean = true,
    ): BidderOpeningQueryService = service(FakeBids(bids, hasBidder), hasMembership)

    private fun service(
        bids: FakeBids,
        hasMembership: Boolean = true,
    ): BidderOpeningQueryService = BidderOpeningQueryService(bids, BidderBidSample.myCompanyReader(bids, hasMembership), CLOCK)

    private fun query(
        months: Int = 3,
        isFirstPlaceOnly: Boolean = false,
        page: Int = 0,
        size: Int = 10,
    ) = BidderOpeningPageQuery(BidAnalysisPeriodQuery(months, bidType = null), isFirstPlaceOnly, page, size)

    private companion object {
        const val UNKNOWN_BIDDER_ID = 8
    }
}

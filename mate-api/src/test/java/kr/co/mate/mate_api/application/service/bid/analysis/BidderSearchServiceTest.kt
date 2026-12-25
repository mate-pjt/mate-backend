package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchResult
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.BIDDER_ID
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.FakeBids
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime

class BidderSearchServiceTest {
    private val bids = FakeBids()
    private val service = BidderSearchService(bids, BidderBidSample.CLOCK)

    @Test
    fun `상호로 열 곳까지 찾고 최근 열두 달의 투찰 수를 붙인다`() {
        val found = service.search("  한빛 ")

        assertThat(found).hasSize(10)
        assertThat(found.first()).isEqualTo(BidderSearchResult(BIDDER_ID, "한빛 0", "대전광역시", bidCount = BIDDER_ID * 10))
        assertThat(bids.filters.single().openedFrom).isEqualTo(OffsetDateTime.parse("2025-12-25T00:00:00+09:00"))
        assertThat(bids.filters.single().bidType).isNull()
    }

    @Test
    fun `사업자번호는 하이픈이 있어도 그 업체 하나만 찾는다`() {
        assertThat(service.search("999-00-00001").map { it.bidderId }).containsExactly(BIDDER_ID)
        assertThat(service.search(BidderBidSample.BUSINESS_NUMBER).map { it.bidderId }).containsExactly(BIDDER_ID)
        assertThat(service.search("1234567890")).isEmpty()
    }

    @Test
    fun `너무 짧거나 긴 검색어는 받지 않는다`() {
        listOf("", "   ", " 한 ", "가".repeat(51)).forEach { assertThrows<MateException> { service.search(it) } }

        assertThat(bids.filters).isEmpty()
    }
}

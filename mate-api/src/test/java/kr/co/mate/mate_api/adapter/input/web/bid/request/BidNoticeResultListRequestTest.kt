package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BidNoticeResultListRequestTest {
    @Test
    fun `RESULT accepts inclusive final award amount bounds`() {
        val query =
            BidNoticeListRequest(
                view = BidNoticeListView.RESULT,
                successfulBidAmountMin = 100,
                successfulBidAmountMax = 100,
            ).toQuery()
        assertThat(query.successfulBidAmountMin).isEqualTo(100)
        assertThat(query.successfulBidAmountMax).isEqualTo(100)
    }

    @Test
    fun `invalid amount ranges and other views are rejected`() {
        listOf(
            BidNoticeListRequest(view = BidNoticeListView.RESULT, successfulBidAmountMin = -1),
            BidNoticeListRequest(view = BidNoticeListView.RESULT, successfulBidAmountMax = -1),
            BidNoticeListRequest(view = BidNoticeListView.RESULT, successfulBidAmountMin = 2, successfulBidAmountMax = 1),
            BidNoticeListRequest(view = BidNoticeListView.ALL, successfulBidAmountMin = 0),
            BidNoticeListRequest(successfulBidAmountMax = 0),
        ).forEach { request -> assertThatThrownBy { request.toQuery() }.isInstanceOf(MateException::class.java) }
    }
}

package kr.co.mate.mate_api.adapter.input.web.bidnoticealert

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class AccountBidNoticeAlertNoStoreFilterTest {
    private val filter = AccountBidNoticeAlertNoStoreFilter()

    @Test
    fun `exact and child alert paths receive no-store`() {
        assertNoStore("/api/v1/me/bid-notice-alerts")
        assertNoStore("/api/v1/me/bid-notice-alerts/77")
        assertNoStore("/api/v1/me/bid-notice-alert-releases")
    }

    @Test
    fun `unrelated and lookalike paths remain outside filter scope`() {
        assertNoCacheControl("/api/v1/me/notifications")
        assertNoCacheControl("/api/v1/me/bid-notice-alerts-archive")
    }

    private fun assertNoStore(path: String) {
        val response = filter(path)
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store")
    }

    private fun assertNoCacheControl(path: String) {
        val response = filter(path)
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).isNull()
    }

    private fun filter(path: String): MockHttpServletResponse {
        val request = MockHttpServletRequest("GET", path)
        val response = MockHttpServletResponse()
        filter.doFilter(request, response, MockFilterChain())
        return response
    }
}

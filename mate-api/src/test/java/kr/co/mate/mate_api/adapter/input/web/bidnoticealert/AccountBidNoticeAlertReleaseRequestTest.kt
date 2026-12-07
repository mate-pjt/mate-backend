package kr.co.mate.mate_api.adapter.input.web.bidnoticealert

import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.ObjectMapper

class AccountBidNoticeAlertReleaseRequestTest {
    private val mapper = ObjectMapper()

    @Test
    fun `selected ids are kept in request order with duplicates removed`() {
        val request = parse("""{"scope":"SELECTED","bidNoticeIds":[3,1,3,2,1]}""")

        assertThat(request.scope).isEqualTo(AccountBidNoticeAlertReleaseScope.SELECTED)
        assertThat(request.bidNoticeIds).containsExactly(3L, 1L, 2L)
    }

    @Test
    fun `selected accepts exactly one thousand ids`() {
        val request = parse("""{"scope":"SELECTED","bidNoticeIds":[${(1..1000).joinToString(",")}]}""")

        assertThat(request.bidNoticeIds).hasSize(1000)
    }

    @Test
    fun `all scope accepts only the scope key`() {
        val request = parse("""{"scope":"ALL"}""")

        assertThat(request.scope).isEqualTo(AccountBidNoticeAlertReleaseScope.ALL)
        assertThat(request.bidNoticeIds).isEmpty()
    }

    @Test
    fun `more than one thousand ids is rejected even when duplicates would shrink the list`() {
        assertInvalid("""{"scope":"SELECTED","bidNoticeIds":[${List(1001) { 1 }.joinToString(",")}]}""")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}", "null", "[]", "{\"scope\":null}", "{\"scope\":0}", "{\"scope\":\"UNKNOWN\"}",
            "{\"scope\":\"ALL\",\"bidNoticeIds\":[1]}", "{\"scope\":\"ALL\",\"accountId\":999}",
            "{\"scope\":\"SELECTED\"}", "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[]}",
            "{\"scope\":\"SELECTED\",\"bidNoticeIds\":1}",
            "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[0]}", "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[-1]}",
            "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[1.5]}", "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[\"1\"]}",
            "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[true]}", "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[null]}",
            "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[9223372036854775808]}",
            "{\"scope\":\"SELECTED\",\"bidNoticeIds\":[1],\"accountId\":999}",
        ],
    )
    fun `invalid release JSON is rejected without coercion`(body: String) {
        assertInvalid(body)
    }

    private fun parse(body: String) = AccountBidNoticeAlertReleaseRequest.fromJson(mapper.readTree(body))

    private fun assertInvalid(body: String) {
        assertThatThrownBy { parse(body) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }
}

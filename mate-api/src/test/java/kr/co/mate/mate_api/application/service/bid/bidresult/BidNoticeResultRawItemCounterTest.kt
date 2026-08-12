package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemContainerReader
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class BidNoticeResultRawItemCounterTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val counter = BidNoticeResultRawItemCounter(NaraBidResultItemContainerReader())

    @Test
    @DisplayName("공식 items 배열의 원소 수를 반환한다")
    fun count_directItemsArray_returnsSize() {
        val payload = payload("""{"items":[{"id":2},{"id":1}]}""")

        assertThat(counter.count(payload)).isEqualTo(2)
    }

    @Test
    @DisplayName("legacy wrapper의 배열과 단건 객체 원소 수를 반환한다")
    fun count_legacyItemArrayAndObject_returnsSize() {
        val arrayPayload = payload("""{"items":{"item":[{"id":1},{"id":2}]}}""")
        val objectPayload = payload("""{"items":{"item":{"id":1}}}""")

        assertThat(counter.count(arrayPayload)).isEqualTo(2)
        assertThat(counter.count(objectPayload)).isEqualTo(1)
    }

    @Test
    @DisplayName("누락, null, blank와 빈 wrapper는 0을 반환한다")
    fun count_emptyItemContainers_returnsZero() {
        val emptyBodies =
            listOf(
                "{}",
                """{"items":null}""",
                """{"items":"  "}""",
                """{"items":{}}""",
                """{"items":{"item":null}}""",
                """{"items":{"item":"  "}}""",
            )

        assertThat(emptyBodies.map { counter.count(payload(it)) }).containsOnly(0)
    }

    @Test
    @DisplayName("정의되지 않은 scalar와 direct 객체는 item으로 추측하지 않는다")
    fun count_invalidOrUnknownItemContainers_returnsZero() {
        val unsupportedBodies =
            listOf(
                """{"items":1}""",
                """{"items":true}""",
                """{"items":{"item":1}}""",
                """{"items":{"id":1}}""",
            )

        assertThat(unsupportedBodies.map { counter.count(payload(it)) }).containsOnly(0)
    }

    private fun payload(body: String) = jsonMapper.readTree("""{"response":{"body":$body}}""")
}

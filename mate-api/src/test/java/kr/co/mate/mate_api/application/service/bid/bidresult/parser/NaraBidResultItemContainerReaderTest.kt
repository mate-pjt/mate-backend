package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidResultItemContainerReaderTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val reader = NaraBidResultItemContainerReader()

    @Test
    @DisplayName("공식 배열은 원문 node reference와 순서를 유지한다")
    fun read_directArray_preservesNodeReferencesAndOrder() {
        val body = body("""{"items":[{"id":2},{"id":1}]}""")
        val originalItems = body.path("items")

        val result = reader.read(body) as NaraBidResultItemContainerReadResult.Resolved

        assertThat(result.items).hasSize(2)
        assertThat(result.items[0]).isSameAs(originalItems.path(0))
        assertThat(result.items[1]).isSameAs(originalItems.path(1))
    }

    @Test
    @DisplayName("legacy wrapper의 배열과 단건 객체를 원문 node 그대로 반환한다")
    fun read_legacyArrayAndObject_preservesNodeReferences() {
        val arrayBody = body("""{"items":{"item":[{"id":1},{"id":2}]}}""")
        val objectBody = body("""{"items":{"item":{"id":1}}}""")

        val arrayResult = reader.read(arrayBody) as NaraBidResultItemContainerReadResult.Resolved
        val objectResult = reader.read(objectBody) as NaraBidResultItemContainerReadResult.Resolved

        assertThat(arrayResult.items[0]).isSameAs(arrayBody.path("items").path("item").path(0))
        assertThat(arrayResult.items[1]).isSameAs(arrayBody.path("items").path("item").path(1))
        assertThat(objectResult.items.single()).isSameAs(objectBody.path("items").path("item"))
    }

    @Test
    @DisplayName("빈 items 객체와 정확한 빈 item wrapper만 빈 container로 읽는다")
    fun read_exactEmptyContainers_returnsEmptyContainer() {
        val bodies =
            listOf(
                body("""{"items":{}}"""),
                body("""{"items":{"item":null}}"""),
                body("""{"items":{"item":"  "}}"""),
                body("""{"items":{"item":[]}}"""),
            )

        assertThat(bodies.map(reader::read))
            .containsOnly(NaraBidResultItemContainerReadResult.Resolved(emptyList()))
    }

    @Test
    @DisplayName("item이 없고 unknown field가 있는 items 객체는 지원하지 않는 container다")
    fun read_unknownObjectWithoutItem_returnsInvalid() {
        val body = body("""{"items":{"bidNtceNo":"R26BK00000001"}}""")

        val result = reader.read(body)

        assertThat(result).isEqualTo(NaraBidResultItemContainerReadResult.Invalid)
    }

    @Test
    @DisplayName("items와 items.item의 scalar는 지원하지 않는 container다")
    fun read_scalarContainers_returnsInvalid() {
        val bodies =
            listOf(
                body("""{"items":1}"""),
                body("""{"items":true}"""),
                body("""{"items":{"item":1}}"""),
                body("""{"items":{"item":false}}"""),
            )

        assertThat(bodies.map(reader::read)).containsOnly(NaraBidResultItemContainerReadResult.Invalid)
    }

    private fun body(json: String) = jsonMapper.readTree(json)
}

package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 나라장터 BID_RESULT body에서 지원하는 item container만 원문 순서대로 읽는다. */
@Component
class NaraBidResultItemContainerReader {
    /** 공식 배열, 정확한 item wrapper 또는 호환용 빈 객체만 판독한다. */
    fun read(body: JsonNode): NaraBidResultItemContainerReadResult {
        val items = body.path(ITEMS)
        return when {
            items.isArray -> resolved(items)
            items.isMissingNode || items.isNull || items.isEmptyString() -> resolved()
            !items.isObject -> NaraBidResultItemContainerReadResult.Invalid
            else -> readLegacyWrapper(items)
        }
    }

    private fun readLegacyWrapper(items: JsonNode): NaraBidResultItemContainerReadResult {
        if (items.size() == 0) return resolved()
        val item = items.path(ITEM)
        if (items.size() != 1 || item.isMissingNode) return NaraBidResultItemContainerReadResult.Invalid
        return when {
            item.isArray -> resolved(item)
            item.isObject -> resolved(listOf(item))
            item.isNull || item.isEmptyString() -> resolved()
            else -> NaraBidResultItemContainerReadResult.Invalid
        }
    }

    private fun resolved(items: JsonNode): NaraBidResultItemContainerReadResult = resolved(items.toList())

    private fun resolved(items: List<JsonNode> = emptyList()): NaraBidResultItemContainerReadResult =
        NaraBidResultItemContainerReadResult.Resolved(items)

    private fun JsonNode.isEmptyString(): Boolean = isString && stringValue().isBlank()

    private companion object {
        const val ITEMS = "items"
        const val ITEM = "item"
    }
}

/** BID_RESULT item container가 지원되는 표현인지 나타낸다. */
sealed interface NaraBidResultItemContainerReadResult {
    /** container에서 원문 node와 순서를 유지해 읽은 item 목록이다. */
    data class Resolved(
        val items: List<JsonNode>,
    ) : NaraBidResultItemContainerReadResult

    /** scalar나 unknown field처럼 BID_RESULT가 정의하지 않은 container 표현이다. */
    data object Invalid : NaraBidResultItemContainerReadResult
}

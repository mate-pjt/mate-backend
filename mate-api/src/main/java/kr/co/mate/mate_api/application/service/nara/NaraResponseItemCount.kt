package kr.co.mate.mate_api.application.service.nara

import tools.jackson.databind.JsonNode

/**
 * 나라장터 응답 원문에 들어 있는 항목 수를 센다. 원문을 저장할 때 기록하는 값이며 항목의 뜻은 해석하지 않는다.
 *
 * 항목은 `items.item` 배열, `items.item` 객체 하나, `items` 배열로 올 수 있다.
 *
 * @receiver `response`부터 시작하는 나라장터 응답 원문
 * @return 항목 수. 항목이 없거나 모르는 모양이면 0
 */
internal fun JsonNode.countNaraResponseItems(): Int {
    val items = path("response").path("body").path("items")
    val item = items.path("item")
    return when {
        item.isArray -> item.size()
        item.isObject -> 1
        items.isArray -> items.size()
        else -> 0
    }
}

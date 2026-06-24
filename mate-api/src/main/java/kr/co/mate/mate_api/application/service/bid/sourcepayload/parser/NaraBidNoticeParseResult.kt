package kr.co.mate.mate_api.application.service.bid.sourcepayload.parser

/**
 * 나라장터 source payload parser 결과다.
 *
 * batchFailure가 있으면 page 전체 처리 실패이고, 없으면 parsedItems와 itemFailures를 함께 저장 단계로 넘긴다.
 */
data class NaraBidNoticeParseResult(
    val parsedItems: List<NaraBidNoticeParsedItem>,
    val itemFailures: List<NaraBidNoticeParseFailure>,
    val batchFailure: NaraBidNoticeBatchFailure? = null,
) {
    val hasBatchFailure: Boolean
        get() = batchFailure != null

    companion object {
        fun batchFailure(failure: NaraBidNoticeBatchFailure): NaraBidNoticeParseResult =
            NaraBidNoticeParseResult(
                parsedItems = emptyList(),
                itemFailures = emptyList(),
                batchFailure = failure,
            )
    }
}

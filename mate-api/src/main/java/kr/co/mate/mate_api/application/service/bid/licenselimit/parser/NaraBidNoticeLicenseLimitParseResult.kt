package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

/**
 * 나라장터 면허제한 payload parser 결과다.
 */
data class NaraBidNoticeLicenseLimitParseResult(
    val parsedItems: List<NaraBidNoticeLicenseLimitParsedItem>,
    val itemFailures: List<NaraBidNoticeLicenseLimitParseFailure>,
    val batchFailure: NaraBidNoticeLicenseLimitBatchFailure?,
) {
    val itemCount: Int = parsedItems.size + itemFailures.size
    val isBatchSuccess: Boolean = batchFailure == null

    companion object {
        /**
         * envelope 문제처럼 payload 전체를 item 단위로 나눌 수 없을 때 사용한다.
         */
        fun batchFailure(batchFailure: NaraBidNoticeLicenseLimitBatchFailure): NaraBidNoticeLicenseLimitParseResult =
            NaraBidNoticeLicenseLimitParseResult(
                parsedItems = emptyList(),
                itemFailures = emptyList(),
                batchFailure = batchFailure,
            )
    }
}

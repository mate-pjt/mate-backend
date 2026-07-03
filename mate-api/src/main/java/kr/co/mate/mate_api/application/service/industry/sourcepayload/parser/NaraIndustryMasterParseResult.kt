package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 나라장터 업종 마스터 원문 parser 결과다.
 */
data class NaraIndustryMasterParseResult(
    val parsedItems: List<NaraIndustryMasterParsedItem>,
    val batchFailure: NaraIndustryMasterBatchFailure?,
    val itemCount: Int,
) {
    val isSuccess: Boolean = batchFailure == null

    companion object {
        /**
         * 원문 envelope 또는 필수 item 값 문제로 batch 전체를 실패 처리할 때 사용한다.
         */
        fun batchFailure(
            batchFailure: NaraIndustryMasterBatchFailure,
            itemCount: Int,
        ): NaraIndustryMasterParseResult =
            NaraIndustryMasterParseResult(
                parsedItems = emptyList(),
                batchFailure = batchFailure,
                itemCount = itemCount,
            )
    }
}

package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 나라장터 업종 마스터 원문 parser 결과다.
 */
data class NaraIndustryMasterParseResult(
    val parsedItems: List<NaraIndustryMasterParsedItem>,
    val batchFailure: NaraIndustryMasterBatchFailure?,
    val itemCount: Int,
    val itemFailures: List<NaraIndustryMasterItemFailure> = emptyList(),
) {
    val isSuccess: Boolean = batchFailure == null && itemFailures.isEmpty()
    val failedItemCount: Int = itemFailures.map { it.itemIndex }.distinct().size
    val deferredRelationItemCount: Int =
        itemFailures
            .filter { it.scope == "RELATION" }
            .map { it.itemIndex }
            .distinct()
            .size

    companion object {
        /**
         * 원문 구조를 신뢰할 수 없을 때 항목 결과 없이 반환한다.
         * @param batchFailure 원문 값을 포함하지 않는 구조 오류
         * @param itemCount 접수 시 관측 가능한 원문 항목 수
         * @return 개별 항목으로 분류하지 않은 페이지 실패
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

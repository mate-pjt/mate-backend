package kr.co.mate.mate_api.application.service.bid.participationregion.parser

/**
 * 나라장터 참가가능지역 원문 JSON parser 결과다.
 */
data class NaraBidNoticeParticipationRegionParseResult(
    val parsedItems: List<NaraBidNoticeParticipationRegionParsedItem>,
    val itemFailures: List<NaraBidNoticeParticipationRegionParseFailure>,
    val batchFailure: NaraBidNoticeParticipationRegionBatchFailure?,
) {
    val itemCount: Int = parsedItems.size + itemFailures.size

    companion object {
        /**
         * 원문 envelope 문제로 batch 전체를 실패 처리할 때 사용한다.
         */
        fun batchFailure(batchFailure: NaraBidNoticeParticipationRegionBatchFailure): NaraBidNoticeParticipationRegionParseResult =
            NaraBidNoticeParticipationRegionParseResult(
                parsedItems = emptyList(),
                itemFailures = emptyList(),
                batchFailure = batchFailure,
            )
    }
}

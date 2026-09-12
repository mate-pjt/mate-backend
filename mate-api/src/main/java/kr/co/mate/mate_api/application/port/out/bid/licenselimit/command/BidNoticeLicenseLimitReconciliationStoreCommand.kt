package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry

/** expected 게시 checkpoint와 다시 계산한 whole final set을 원자 저장 경계로 전달한다. */
data class BidNoticeLicenseLimitReconciliationStoreCommand(
    val entries: List<BidNoticeLicenseLimitReconciliationStoreEntry>,
) {
    init {
        val ids = entries.map(BidNoticeLicenseLimitReconciliationStoreEntry::bidNoticeId)
        require(ids.isNotEmpty() && ids == ids.sorted() && ids.distinct().size == ids.size) {
            "업종 관계 재계산 저장 명령은 공고 ID 오름차순의 유일한 집합이어야 합니다."
        }
    }
}

data class BidNoticeLicenseLimitReconciliationStoreEntry(
    val bidNoticeId: Long,
    val expectedSourcePayloadId: Long,
    val expectedCollectionRunId: Long,
    val expectedFinalIndustryFingerprint: String?,
    val industries: List<BidNoticeLicenseLimitFinalIndustry>,
    val finalIndustryFingerprint: String,
    val expectedSelectedSourceCount: Int? = null,
    val expectedSelectedSourcePayloadIds: Set<Long> = setOf(expectedSourcePayloadId),
)

package kr.co.mate.mate_api.application.port.out.bid.notice.result

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey

data class BidNoticeUpsertResult(
    val insertedCount: Int,
    val updatedCount: Int,
    val unchangedCount: Int = 0,
    val activeNoticeKeys: Set<BidNoticeSourceKey> = emptySet(),
) {
    val totalCount: Int
        get() = insertedCount + updatedCount + unchangedCount

    companion object {
        val EMPTY =
            BidNoticeUpsertResult(
                insertedCount = 0,
                updatedCount = 0,
                unchangedCount = 0,
                activeNoticeKeys = emptySet(),
            )
    }
}

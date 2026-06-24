package kr.co.mate.mate_api.application.port.out.bid.notice.result

data class BidNoticeUpsertResult(
    val insertedCount: Int,
    val updatedCount: Int,
) {
    val totalCount: Int
        get() = insertedCount + updatedCount

    companion object {
        val EMPTY = BidNoticeUpsertResult(insertedCount = 0, updatedCount = 0)
    }
}

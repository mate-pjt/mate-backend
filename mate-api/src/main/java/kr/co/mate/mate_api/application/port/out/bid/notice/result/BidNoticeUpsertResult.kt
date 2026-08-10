package kr.co.mate.mate_api.application.port.out.bid.notice.result

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey

/**
 * 공고 bulk 저장의 실제 DB 반영 결과를 Finalizer에 전달한다.
 *
 * `appliedNoticeKeys`는 조건부 INSERT 또는 UPDATE가 실제 실행된 공고만 포함하며 호출자가 반드시 명시한다.
 */
data class BidNoticeUpsertResult(
    val insertedCount: Int,
    val updatedCount: Int,
    val unchangedCount: Int = 0,
    val activeNoticeKeys: Set<BidNoticeSourceKey> = emptySet(),
    val appliedNoticeKeys: Set<BidNoticeSourceKey>,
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
                appliedNoticeKeys = emptySet(),
            )
    }
}

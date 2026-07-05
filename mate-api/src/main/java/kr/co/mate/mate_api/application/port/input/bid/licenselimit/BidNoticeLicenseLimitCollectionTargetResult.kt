package kr.co.mate.mate_api.application.port.input.bid.licenselimit

import java.time.OffsetDateTime

/**
 * Airflow가 나라장터 면허제한 API를 호출할 대상 공고 목록이다.
 */
data class BidNoticeLicenseLimitCollectionTargetResult(
    val items: List<BidNoticeLicenseLimitCollectionTargetItem>,
    val totalCandidateCount: Long?,
)

/**
 * 면허제한 수집이 필요한 공고 한 건이다.
 */
data class BidNoticeLicenseLimitCollectionTargetItem(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: String,
    val bidNoticeName: String,
    val bidNoticeDate: OffsetDateTime?,
    val bidCloseDate: OffsetDateTime?,
    val collectionReason: BidNoticeLicenseLimitCollectionReason,
)

/**
 * 공고가 면허제한 수집 대상으로 선정된 이유다.
 */
enum class BidNoticeLicenseLimitCollectionReason {
    /** 아직 면허제한 수집 완료 기록이 없는 공고다. */
    LICENSE_LIMIT_NOT_COLLECTED,

    /** 이전 면허제한 수집이 실패해 재시도가 필요한 공고다. */
    LICENSE_LIMIT_FAILED,
}

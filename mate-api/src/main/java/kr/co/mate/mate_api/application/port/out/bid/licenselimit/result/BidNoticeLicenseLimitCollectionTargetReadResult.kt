package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

import java.time.OffsetDateTime

/**
 * DB에서 조회한 면허제한 수집 대상 공고 목록이다.
 */
data class BidNoticeLicenseLimitCollectionTargetReadResult(
    val items: List<BidNoticeLicenseLimitCollectionTargetReadModel>,
    val totalCandidateCount: Long,
)

/**
 * 나라장터 면허제한 API 호출에 필요한 공고 한 건의 DB 조회 결과다.
 */
data class BidNoticeLicenseLimitCollectionTargetReadModel(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: String,
    val bidNoticeName: String,
    val bidNoticeDate: OffsetDateTime?,
    val bidCloseDate: OffsetDateTime?,
    val collectionReason: BidNoticeLicenseLimitCollectionTargetReadReason,
)

/**
 * 조회된 공고가 수집 대상에 포함된 DB 기준 이유다.
 */
enum class BidNoticeLicenseLimitCollectionTargetReadReason {
    /** 완료 기록이 없어 처음 수집해야 하는 공고다. */
    LICENSE_LIMIT_NOT_COLLECTED,

    /** 이전 수집이 실패했거나 부분 실패해 다시 수집해야 하는 공고다. */
    LICENSE_LIMIT_FAILED,
}

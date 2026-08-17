package kr.co.mate.mate_api.application.port.input.bid.display

import java.time.OffsetDateTime

/** 독립 조회 section의 Backend 수집 진행 상태다. */
enum class BidNoticeSectionCollectionStatus {
    NOT_REQUESTED,
    PENDING,
    PROCESSING,
    SUCCEEDED,
    PARTIALLY_FAILED,
    FAILED,
}

/** 원천 오류 문구를 노출하지 않고 수집 상태를 설명하는 안정적인 사유 코드다. */
enum class BidNoticeSectionCollectionReasonCode {
    NO_COLLECTION_REQUEST,
    WAITING_FOR_SOURCE,
    WAITING_FOR_RETRY,
    SOURCE_PROCESSING,
    COLLECTION_COMPLETED,
    CURRENT_RESULT_NOT_CONFIRMED,
    ITEM_PROCESSING_PARTIALLY_FAILED,
    EXTERNAL_COLLECTION_FAILED,
    SOURCE_PROCESSING_FAILED,
    UPSTREAM_SKIPPED,
    COLLECTION_ABORTED,
}

enum class BidNoticeSectionFreshness {
    NO_SUCCESS,
    CURRENT,
    STALE,
}

data class BidNoticeSectionCollectionState(
    val status: BidNoticeSectionCollectionStatus,
    val reasonCode: BidNoticeSectionCollectionReasonCode,
    val freshness: BidNoticeSectionFreshness,
    val lastAttemptedAt: OffsetDateTime?,
    val lastSuccessfulAt: OffsetDateTime?,
    val sourceVersionAt: OffsetDateTime?,
)

enum class BidNoticeValueAvailability {
    PROVIDED,
    NOT_EVALUATED,
    SOURCE_NOT_PROVIDED,
    NOT_APPLICABLE,
    INCOMPLETE_INPUT,
    INVALID_SOURCE,
}

package kr.co.mate.mate_api.domain.bid.entity.enums

enum class SourcePayloadStatus {
    RECEIVED,
    PROCESSING,
    RETRY_WAIT,
    PROCESSED,
    PROCESSED_WITH_ERRORS,
    FAILED,
}

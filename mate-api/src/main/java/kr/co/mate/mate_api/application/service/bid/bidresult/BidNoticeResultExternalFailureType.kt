package kr.co.mate.mate_api.application.service.bid.bidresult

/** Pipeline의 공통 RemoteErrorType 중 비밀값 없이 저장 가능한 분류다. */
enum class BidNoticeResultExternalFailureType {
    TIMEOUT,
    CONNECTION_ERROR,
    RATE_LIMITED,
    REMOTE_SERVER_ERROR,
    AUTHENTICATION_ERROR,
    INVALID_REQUEST,
    CONTRACT_ERROR,
    REMOTE_BUSINESS_ERROR,
    UNKNOWN_REMOTE_ERROR,
}

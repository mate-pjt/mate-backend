package kr.co.mate.mate_api.domain.matchedbidemail

/** 외부 메일 경계에서 확인한 접수 결과다. 일반 timeout은 미접수가 확인된 결과가 아니다. */
enum class MatchedBidEmailSendOutcome {
    ACCEPTED,
    TEMPORARY_NOT_ACCEPTED,
    PERMANENT_NOT_ACCEPTED,
    UNKNOWN,
}

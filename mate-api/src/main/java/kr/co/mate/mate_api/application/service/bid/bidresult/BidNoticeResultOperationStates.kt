package kr.co.mate.mate_api.application.service.bid.bidresult

/** BID_RESULT collection target의 외부 수집 결과다. */
enum class BidNoticeResultTargetOutcome {
    PENDING,
    SOURCE_RECEIVED,
    NO_DATA,
    EXTERNAL_FAILED,
    NOTICE_DELETED,
}

/** 정규화된 BID_RESULT source의 업무 관측 상태다. */
enum class BidNoticeResultSourceObservationStatus {
    HAS_ROWS,
    NO_ROWS,
    FETCH_FAILED,
}

/** 개찰·낙찰 결과 자동 재확인의 수명주기 상태다. */
enum class BidNoticeResultRecheckStatus {
    ACTIVE,
    EXHAUSTED,
    COMPLETED,
}

/** 공고별 개찰·낙찰 결과 실행의 현재 공식 상태다. */
enum class BidNoticeResultStatus {
    NOT_PUBLISHED,
    OPENED,
    AWARD_PENDING,
    AWARDED,
    UNSUCCESSFUL,
    REBID,
}

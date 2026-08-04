package kr.co.mate.mate_api.domain.bid.entity.enums

/** 단건 원문 처리에서 요청 대상 자체를 실제로 확인한 결과다. */
enum class BidNoticeBaseAmountTargetObservation {
    NOT_APPLICABLE,
    SUCCESS,
    NO_DATA,
    FAILURE,
}

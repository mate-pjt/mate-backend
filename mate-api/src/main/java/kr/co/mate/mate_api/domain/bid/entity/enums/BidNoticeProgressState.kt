package kr.co.mate.mate_api.domain.bid.entity.enums

/** 공고의 기간·취소·개찰결과를 조회 시점에 조합한 사용자 표시용 진행상태다. */
enum class BidNoticeProgressState {
    UPCOMING,
    OPEN,
    CLOSED,
    RESULT_AVAILABLE,
    CANCELLED,
}

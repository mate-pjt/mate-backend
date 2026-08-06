package kr.co.mate.mate_api.domain.bid.entity.enums

enum class NaraSourceOperation(
    val bidType: BidType,
) {
    /**
     * 나라장터 공사 분야 입찰공고 목록 조회.
     *
     * 원본 API operation: getBidPblancListInfoCnstwk
     * (Pblanc: public announcement, Cnstwk: construction work)
     */
    GET_BID_PBLANC_LIST_INFO_CNSTWK(BidType.CONSTRUCTION),

    /** 나라장터 물품 분야 입찰공고 목록 조회. */
    GET_BID_PBLANC_LIST_INFO_THNG(BidType.GOODS),

    /** 나라장터 용역 분야 입찰공고 목록 조회. */
    GET_BID_PBLANC_LIST_INFO_SERVC(BidType.SERVICE),
}

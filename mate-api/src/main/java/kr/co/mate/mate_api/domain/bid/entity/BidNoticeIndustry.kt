package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.industry.entity.Industry

class BidNoticeIndustry(
    val bidNotice: BidNotice,
    val industry: Industry,
    isMain: Boolean = false, // 주공종 여부
) {
    var isMain: Boolean = isMain
        protected set
}

package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Component

/** 기존 수동 수집 command가 실제 수용하는 공고 유형에 맞춰 action을 계산한다. */
@Component
class AdminBidNoticeActionPolicy {
    fun availableActions(bidType: BidType): List<AdminBidNoticeAction> =
        buildList {
            if (bidType == BidType.GOODS) {
                add(AdminBidNoticeAction.RECOLLECT_PURCHASE_ITEMS)
            }
            add(AdminBidNoticeAction.RECOLLECT_BASE_AMOUNT)
            add(AdminBidNoticeAction.RECOLLECT_A_VALUE)
        }
}

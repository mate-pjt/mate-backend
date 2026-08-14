package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeAction
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class AdminBidNoticeActionPolicyTest {
    private val policy = AdminBidNoticeActionPolicy()

    @Test
    @DisplayName("물품 공고만 구매품목 재수집 작업을 제공한다")
    fun availableActions_purchaseItemAction_isGoodsOnly() {
        assertThat(policy.availableActions(BidType.GOODS))
            .contains(AdminBidNoticeAction.RECOLLECT_PURCHASE_ITEMS)
        assertThat(policy.availableActions(BidType.CONSTRUCTION))
            .doesNotContain(AdminBidNoticeAction.RECOLLECT_PURCHASE_ITEMS)
        assertThat(policy.availableActions(BidType.SERVICE))
            .doesNotContain(AdminBidNoticeAction.RECOLLECT_PURCHASE_ITEMS)
    }
}

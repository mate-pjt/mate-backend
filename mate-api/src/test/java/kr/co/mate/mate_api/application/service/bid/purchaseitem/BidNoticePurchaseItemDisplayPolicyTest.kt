package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BidNoticePurchaseItemDisplayPolicyTest {
    @Test
    fun `성공 lifecycle은 HAS_ROWS 또는 NO_ROWS content만 허용한다`() {
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.contentStatus(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.NO_ROWS,
            ),
        ).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS)
        assertThatThrownBy {
            BidNoticePurchaseItemDisplayPolicy.contentStatus(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.UNKNOWN,
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `미완료와 빈 성공 section의 summary availability를 구분한다`() {
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.totalAmountAvailability(
                BidNoticeSectionCollectionStatus.PROCESSING,
                BidNoticeEnrichmentStatus.UNKNOWN,
                false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.totalAmountAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.NO_ROWS,
                false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.NOT_APPLICABLE)
    }

    @Test
    fun `성공한 품목의 단가 누락은 전체 미제공과 일부 입력 불완전을 구분한다`() {
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.unitPriceRangeAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                itemCount = 2,
                unitPriceValueCount = 0,
                hasRange = false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.unitPriceRangeAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                itemCount = 2,
                unitPriceValueCount = 1,
                hasRange = false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.INCOMPLETE_INPUT)
    }

    @Test
    fun `성공한 품목의 수량 누락은 전체 미제공과 일부 입력 불완전을 구분한다`() {
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.totalQuantityAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                itemCount = 2,
                quantityValueCount = 0,
                hasTotalQuantity = false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.totalQuantityAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                itemCount = 2,
                quantityValueCount = 1,
                hasTotalQuantity = false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.INCOMPLETE_INPUT)
    }

    @Test
    fun `모든 품목의 수량과 단가가 있으면 summary와 item 값을 제공됨으로 표시한다`() {
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.totalQuantityAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                itemCount = 2,
                quantityValueCount = 2,
                hasTotalQuantity = true,
            ),
        ).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.totalAmountAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                hasTotalAmount = true,
            ),
        ).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(
            BidNoticePurchaseItemDisplayPolicy.unitPriceRangeAvailability(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeEnrichmentStatus.HAS_ROWS,
                itemCount = 2,
                unitPriceValueCount = 2,
                hasRange = true,
            ),
        ).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(BidNoticePurchaseItemDisplayPolicy.itemUnitPriceAvailability(true))
            .isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(BidNoticePurchaseItemDisplayPolicy.itemUnitPriceAvailability(false))
            .isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
    }
}

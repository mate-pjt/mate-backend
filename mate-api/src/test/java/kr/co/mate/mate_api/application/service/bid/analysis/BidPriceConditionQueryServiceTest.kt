package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class BidPriceConditionQueryServiceTest {
    @Test
    fun `공사는 계산에 넣을 값을 공고가 공개한 그대로 알려 준다`() {
        assertThat(service(CONSTRUCTION).getConditions(7)).isEqualTo(
            BidPriceConditionResult(
                businessType = BidType.CONSTRUCTION,
                baseAmount = BigDecimal("656260000"),
                estimatedPrice = 596_600_000,
                lowerLimitRate = BigDecimal("89.745"),
                aValue = BigDecimal("42208397"),
                pureConstructionCost = BigDecimal("548051654"),
                reservePriceRangeBeginRate = BigDecimal("-2.5"),
                reservePriceRangeEndRate = BigDecimal("2.5"),
            ),
        )
    }

    @Test
    fun `물품은 모든 분류의 기초금액이 공개됐고 서로 같을 때만 알려 준다`() {
        val million = BASE_AMOUNT.copy(amount = MILLION)
        assertThat(goodsConditions(million).baseAmount).isEqualTo(MILLION)
        assertThat(goodsConditions(million, million).baseAmount).isEqualTo(MILLION)

        val differentAmounts = goodsConditions(million, BASE_AMOUNT.copy(amount = BigDecimal.TEN))
        assertThat(differentAmounts.baseAmount).isNull()
        assertThat(differentAmounts.reservePriceRangeEndRate).isEqualByComparingTo("2.5")
        assertThat(differentAmounts.lowerLimitRate).isEqualByComparingTo("89.745")
        // 한 분류의 금액이 아직 공개되지 않았는데 다른 분류의 금액을 공고 전체의 금액으로 보여 주면 안 된다.
        val oneUnpublished = goodsConditions(million, null)
        assertThat(oneUnpublished.baseAmount).isNull()
        assertThat(oneUnpublished.reservePriceRangeEndRate).isNull()
        assertThat(goodsConditions().baseAmount).isNull()
        // 금액은 아직 0원이어도 범위를 먼저 공개한 분류는 범위를 견줄 수 있다.
        val rangeOnly = goodsConditions(million, BASE_AMOUNT.copy(amount = null))
        assertThat(rangeOnly.baseAmount).isNull()
        assertThat(rangeOnly.reservePriceRangeEndRate).isEqualByComparingTo("2.5")
    }

    @Test
    fun `분류마다 예비가격 범위가 다르면 범위만 비운다`() {
        val narrow = BASE_AMOUNT.copy(reservePriceRangeBeginRate = BigDecimal("-2"), reservePriceRangeEndRate = BigDecimal("2"))

        val conditions = goodsConditions(BASE_AMOUNT, narrow)

        assertThat(conditions.baseAmount).isEqualTo(BASE_AMOUNT.amount)
        assertThat(conditions.reservePriceRangeBeginRate).isNull()
        assertThat(conditions.reservePriceRangeEndRate).isNull()
    }

    @Test
    fun `순공사원가는 공사에만 알려 주고 하한율 0은 모르는 값으로 본다`() {
        assertThat(goodsConditions(BASE_AMOUNT).pureConstructionCost).isNull()
        assertThat(service(CONSTRUCTION.copy(lowerLimitRate = BigDecimal("0.000"))).getConditions(7).lowerLimitRate).isNull()
    }

    @Test
    fun `잘못된 ID는 입력 오류, 공개되지 않았거나 지워진 공고는 조회 대상 없음으로 답한다`() {
        assertThat(errorOf { service(CONSTRUCTION).getConditions(0) }).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(errorOf { service(CONSTRUCTION, isPublished = false).getConditions(7) }).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(errorOf { service(source = null).getConditions(7) }).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun errorOf(request: () -> Any) = assertThrows<MateException> { request() }.errorCode

    private fun goodsConditions(vararg baseAmounts: BaseAmount?): BidPriceConditionResult =
        service(CONSTRUCTION.copy(businessType = BidType.GOODS, baseAmounts = baseAmounts.toList())).getConditions(7)

    private fun service(
        source: BidPriceConditionReadModel?,
        isPublished: Boolean = true,
    ) = BidPriceConditionQueryService(
        reader = BidPriceConditionReader { ids -> if (source == null) emptyMap() else ids.associateWith { source } },
        publicationGuard = BidNoticeUserPublicationGuard { isPublished },
    )

    private companion object {
        private val MILLION = BigDecimal("1000000")
        private val BASE_AMOUNT = BaseAmount(BigDecimal("656260000"), BigDecimal("548051654"), BigDecimal("-2.5"), BigDecimal("2.5"))
        private val CONSTRUCTION =
            BidPriceConditionReadModel(
                businessType = BidType.CONSTRUCTION,
                usesReservePrices = true,
                closesAt = null,
                estimatedPrice = 596_600_000,
                lowerLimitRate = BigDecimal("89.745"),
                aValue = BigDecimal("42208397"),
                baseAmounts = listOf(BASE_AMOUNT),
            )
    }
}

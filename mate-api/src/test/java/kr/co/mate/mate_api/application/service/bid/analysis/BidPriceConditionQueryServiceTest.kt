package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal

class BidPriceConditionQueryServiceTest {
    @Test
    fun `기초금액이 하나인 공사는 계산에 넣을 값을 모두 알려 준다`() {
        assertThat(service(SOURCE).getConditions(7)).isEqualTo(
            BidPriceConditionResult(
                businessType = BidType.CONSTRUCTION,
                baseAmount = BigDecimal("656260000"),
                estimatedPrice = 596_600_000,
                lowerLimitRate = BigDecimal("89.745"),
                aValue = BigDecimal("42208397"),
                pureConstructionCost = BigDecimal("548051654"),
                reservePriceRange = 3,
            ),
        )
    }

    @Test
    fun `입찰분류마다 기초금액이 다르면 하나를 고르지 않고 비워 둔다`() {
        val source = SOURCE.copy(businessType = BidType.GOODS, baseAmounts = listOf(BASE_AMOUNT, BASE_AMOUNT.copy(amount = BigDecimal.TEN)))

        val conditions = service(source).getConditions(7)

        assertThat(conditions.baseAmount).isNull()
        assertThat(conditions.reservePriceRange).isNull()
        assertThat(conditions.lowerLimitRate).isEqualByComparingTo("89.745")
    }

    @Test
    fun `순공사원가는 공사에만 알려 준다`() {
        assertThat(service(SOURCE.copy(businessType = BidType.SERVICE)).getConditions(7).pureConstructionCost).isNull()
    }

    @ParameterizedTest(name = "{0} ~ {1} → {2}")
    @CsvSource("-2, 2, 2", "-3.00, 3.00, 3", "-2.5, 2.5, ", "-2, 0, ", ", , ")
    fun `예비가격 범위는 기초금액 위아래로 똑같은 2퍼센트와 3퍼센트만 알려 준다`(
        beginRate: BigDecimal?,
        endRate: BigDecimal?,
        expected: Int?,
    ) {
        val source = SOURCE.copy(baseAmounts = listOf(BASE_AMOUNT.copy(reserveRangeBeginRate = beginRate, reserveRangeEndRate = endRate)))

        assertThat(service(source).getConditions(7).reservePriceRange).isEqualTo(expected)
    }

    @Test
    fun `잘못된 ID는 입력 오류, 공개되지 않았거나 지워진 공고는 조회 대상 없음으로 답한다`() {
        assertThat(errorOf { service(SOURCE).getConditions(0) }).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(errorOf { service(SOURCE, isPublished = false).getConditions(7) }).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(errorOf { service(source = null).getConditions(7) }).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun errorOf(request: () -> Any) = assertThrows<MateException> { request() }.errorCode

    private fun service(
        source: BidPriceConditionReadModel?,
        isPublished: Boolean = true,
    ) = BidPriceConditionQueryService(
        sourcePort = BidPriceConditionSourcePort { source },
        publicationGuard = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { isPublished }),
    )

    private companion object {
        private val BASE_AMOUNT = BaseAmount(BigDecimal("656260000"), BigDecimal("548051654"), BigDecimal("-3"), BigDecimal("3"))
        private val SOURCE =
            BidPriceConditionReadModel(
                businessType = BidType.CONSTRUCTION,
                estimatedPrice = 596_600_000,
                lowerLimitRate = BigDecimal("89.745"),
                aValue = BigDecimal("42208397"),
                baseAmounts = listOf(BASE_AMOUNT),
            )
    }
}

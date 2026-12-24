package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal

/** 투찰가 계산기에 채울 공고의 값이다. 공개되지 않은 값은 null이다. */
data class BidPriceConditionResponse(
    val businessType: BidType,
    val baseAmount: BigDecimal?,
    val estimatedPrice: Long?,
    val lowerLimitRate: BigDecimal?,
    val aValue: BigDecimal?,
    val pureConstructionCost: BigDecimal?,
    val reservePriceRangeBeginRate: BigDecimal?,
    val reservePriceRangeEndRate: BigDecimal?,
)

/**
 * 계산 조건을 HTTP 응답으로 옮긴다.
 *
 * @receiver 공고에서 고른 계산 조건
 * @return 같은 값을 담은 응답
 */
fun BidPriceConditionResult.toResponse() =
    BidPriceConditionResponse(
        businessType = businessType,
        baseAmount = baseAmount,
        estimatedPrice = estimatedPrice,
        lowerLimitRate = lowerLimitRate,
        aValue = aValue,
        pureConstructionCost = pureConstructionCost,
        reservePriceRangeBeginRate = reservePriceRangeBeginRate,
        reservePriceRangeEndRate = reservePriceRangeEndRate,
    )

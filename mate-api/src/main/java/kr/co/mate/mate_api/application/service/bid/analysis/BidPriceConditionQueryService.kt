package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

/** 공고의 저장값에서 투찰금액 계산에 바로 넣을 수 있는 값만 고른다. */
@Service
@Transactional(readOnly = true)
class BidPriceConditionQueryService(
    private val sourcePort: BidPriceConditionSourcePort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidPriceConditionQueryUseCase {
    override fun getConditions(bidNoticeId: Long): BidPriceConditionResult {
        if (bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        publicationGuard.requirePublished(bidNoticeId)
        val source =
            sourcePort.find(bidNoticeId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=$bidNoticeId")
        // 분류마다 금액이 다르면 어느 분류에 투찰할지 알 수 없으므로 사용자가 직접 넣게 비워 둔다.
        val baseAmount = source.baseAmounts.singleOrNull()
        return BidPriceConditionResult(
            businessType = source.businessType,
            baseAmount = baseAmount?.amount,
            estimatedPrice = source.estimatedPrice,
            lowerLimitRate = source.lowerLimitRate,
            aValue = source.aValue,
            pureConstructionCost = baseAmount?.pureConstructionCost?.takeIf { source.businessType == BidType.CONSTRUCTION },
            reservePriceRange = baseAmount?.reservePriceRange(),
        )
    }

    private fun BaseAmount.reservePriceRange(): Int? =
        STANDARD_RANGES.find { range ->
            val rate = BigDecimal(range)
            reserveRangeBeginRate?.compareTo(rate.negate()) == 0 && reserveRangeEndRate?.compareTo(rate) == 0
        }

    private companion object {
        /** 나라장터가 예비가격 15개를 고르게 나누는 규칙이 정해진 범위 */
        private val STANDARD_RANGES = listOf(2, 3)
    }
}

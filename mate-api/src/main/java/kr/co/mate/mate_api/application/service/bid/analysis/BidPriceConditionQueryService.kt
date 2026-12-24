package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 공고의 저장값에서 투찰금액 계산에 바로 넣을 수 있는 값만 고른다. */
@Service
class BidPriceConditionQueryService(
    private val sourcePort: BidPriceConditionSourcePort,
    private val classificationSelectionResolver: BidNoticeClassificationSelectionResolver,
) : BidPriceConditionQueryUseCase {
    /** A값과 기초금액을 따로 읽는 사이에 새로 수집한 값이 섞이지 않도록 한 시점의 자료만 본다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getConditions(bidNoticeId: Long): BidPriceConditionResult {
        val selection = classificationSelectionResolver.resolve(BidNoticeClassificationSelectionQuery(bidNoticeId, bidClsfcNo = null))
        val source =
            sourcePort.find(bidNoticeId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=$bidNoticeId")
        val baseAmounts = selection.baseAmountsOf(source.baseAmounts)
        val reservePriceRange = baseAmounts.common { it.reservePriceRangeBeginRate to it.reservePriceRangeEndRate }
        return BidPriceConditionResult(
            businessType = source.businessType,
            baseAmount = baseAmounts.common { it.amount },
            estimatedPrice = source.estimatedPrice,
            lowerLimitRate = source.lowerLimitRate?.takeIf { it.signum() > 0 },
            aValue = source.aValue,
            pureConstructionCost = baseAmounts.common { it.pureConstructionCost }?.takeIf { source.businessType == BidType.CONSTRUCTION },
            reservePriceRangeBeginRate = reservePriceRange?.first,
            reservePriceRangeEndRate = reservePriceRange?.second,
        )
    }

    /** 투찰할 수 있는 분류마다의 기초금액이다. 아직 공개되지 않은 분류는 null이다. */
    private fun BidNoticeClassificationSelection.baseAmountsOf(published: Map<String?, BaseAmount>): List<BaseAmount?> =
        when (this) {
            is BidNoticeClassificationSelection.AllClassifications -> classifications.map { published[it.bidClsfcNo] }
            else -> listOf(published[null])
        }

    /** 어느 분류에 투찰해도 같은 값만 고른다. 값이 다르거나 아직 공개되지 않은 분류가 있으면 사용자가 직접 넣게 비워 둔다. */
    private fun <T : Any> List<BaseAmount?>.common(valueOf: (BaseAmount) -> T?): T? = map { it?.let(valueOf) }.distinct().singleOrNull()
}

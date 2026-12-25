package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 공고의 저장값에서 투찰금액 계산에 바로 넣을 수 있는 값만 고른다. */
@Component
class BidPriceConditionReader(
    private val source: BidPriceConditionSourcePort,
) {
    /**
     * 여러 공고의 조건을 한 번에 읽는다.
     *
     * @param bidNoticeIds 공고 ID
     * @return 공고 ID마다의 조건. 없거나 지워진 공고는 빠진다.
     */
    internal fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidPriceConditions> =
        source.findAll(bidNoticeIds).mapValues { (_, notice) ->
            BidPriceConditions(notice.usesReservePrices, notice.closesAt, notice.toResult())
        }

    private fun BidPriceConditionReadModel.toResult(): BidPriceConditionResult {
        val reservePriceRange = common { it.reservePriceRangeBeginRate to it.reservePriceRangeEndRate }
        return BidPriceConditionResult(
            businessType = businessType,
            baseAmount = common { it.amount },
            estimatedPrice = estimatedPrice,
            lowerLimitRate = lowerLimitRate?.takeIf { it.signum() > 0 },
            aValue = aValue,
            pureConstructionCost = common { it.pureConstructionCost }?.takeIf { businessType == BidType.CONSTRUCTION },
            reservePriceRangeBeginRate = reservePriceRange?.first,
            reservePriceRangeEndRate = reservePriceRange?.second,
        )
    }

    /** 어느 분류에 투찰해도 같은 값만 고른다. 값이 다르거나 아직 공개되지 않은 분류가 있으면 사용자가 직접 넣게 비워 둔다. */
    private fun <T : Any> BidPriceConditionReadModel.common(valueOf: (BaseAmount) -> T?): T? =
        baseAmounts.map { it?.let(valueOf) }.distinct().singleOrNull()
}

/** 공고 하나의 투찰금액 계산 조건이다. */
internal data class BidPriceConditions(
    /** 예비가격 15개 중 네 개를 뽑아 예정가격을 정하는 공고인지 */
    val usesReservePrices: Boolean,
    /** 투찰을 마감하는 시각. 알 수 없으면 null이다. */
    val closesAt: OffsetDateTime?,
    val result: BidPriceConditionResult,
) {
    /** 아직 투찰할 수 있는지 본다. 마감하는 시각을 모르면 할 수 없다고 본다. */
    fun isOpenAt(now: OffsetDateTime): Boolean = closesAt?.isAfter(now) == true

    /** 탈락선을 정하는 값. 기초금액, 낙찰하한율, A값 중 모르는 것이 있으면 null이다. */
    fun rule(): BidOpeningRule? {
        return BidOpeningRule(
            baseAmount = result.baseAmount ?: return null,
            lowerLimitRate = result.lowerLimitRate ?: return null,
            aValue = result.aValue ?: return null,
            pureConstructionCost = result.pureConstructionCost,
        )
    }
}

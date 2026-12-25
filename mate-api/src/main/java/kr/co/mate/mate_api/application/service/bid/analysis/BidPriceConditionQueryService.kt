package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 공개된 공고 하나의 투찰금액 계산 조건을 알려 준다. */
@Service
class BidPriceConditionQueryService(
    private val reader: BidPriceConditionReader,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidPriceConditionQueryUseCase {
    /** A값과 기초금액을 따로 읽는 사이에 새로 수집한 값이 섞이지 않도록 한 시점의 자료만 본다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getConditions(bidNoticeId: Long): BidPriceConditionResult {
        if (bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        publicationGuard.requirePublished(bidNoticeId)
        return reader.findAll(listOf(bidNoticeId))[bidNoticeId]?.result
            ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=$bidNoticeId")
    }
}

/** 공고의 저장값에서 투찰금액 계산에 바로 넣을 수 있는 값만 고른다. */
@Component
class BidPriceConditionReader(
    private val sourcePort: BidPriceConditionSourcePort,
) {
    /**
     * 여러 공고의 조건을 한 번에 읽는다.
     *
     * @param bidNoticeIds 공고 ID
     * @return 공고 ID마다의 조건. 없거나 지워진 공고는 빠진다.
     */
    internal fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidPriceConditions> =
        sourcePort.findAll(bidNoticeIds).mapValues { (_, source) ->
            BidPriceConditions(source.usesReservePrices, source.closesAt, resultOf(source))
        }

    private fun resultOf(source: BidPriceConditionReadModel): BidPriceConditionResult {
        val baseAmounts = source.baseAmounts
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

    /** 어느 분류에 투찰해도 같은 값만 고른다. 값이 다르거나 아직 공개되지 않은 분류가 있으면 사용자가 직접 넣게 비워 둔다. */
    private fun <T : Any> List<BaseAmount?>.common(valueOf: (BaseAmount) -> T?): T? = map { it?.let(valueOf) }.distinct().singleOrNull()
}

/** 공고 하나의 투찰금액 계산 조건이다. */
internal data class BidPriceConditions(
    /** 예비가격 15개 중 네 개를 뽑아 예정가격을 정하는 공고인지 */
    val usesReservePrices: Boolean,
    /** 투찰을 마감하는 시각. 알 수 없거나 더 투찰할 수 없으면 null이다. */
    val closesAt: OffsetDateTime?,
    val result: BidPriceConditionResult,
) {
    /** 탈락선을 정하는 값. 기초금액, 낙찰하한율, A값 중 모르는 것이 있으면 null이다. */
    fun rule(): BidOpeningRule? =
        result.run { BidOpeningRule(baseAmount ?: return null, lowerLimitRate ?: return null, aValue ?: return null, pureConstructionCost) }
}

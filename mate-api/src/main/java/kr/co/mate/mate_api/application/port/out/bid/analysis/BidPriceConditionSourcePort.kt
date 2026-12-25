package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 투찰금액을 계산할 때 쓰는 공고의 저장값을 읽는다. */
fun interface BidPriceConditionSourcePort {
    /**
     * 저장된 값을 고치거나 추정하지 않고 돌려준다.
     *
     * @param bidNoticeIds 공고 ID. 비어 있으면 빈 결과를 돌려준다.
     * @return 공고 ID마다의 저장값. 없거나 지워진 공고는 빠진다.
     */
    fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidPriceConditionReadModel>
}

/** 공고 하나의 계산 조건이다. 나라장터가 주지 않은 값은 null이다. */
data class BidPriceConditionReadModel(
    val businessType: BidType,
    /** 예비가격 15개 중 네 개를 뽑아 예정가격을 정하는 공고인지 */
    val usesReservePrices: Boolean,
    /** 투찰을 마감하는 시각. 마감 시각이 따로 없으면 개찰 시각이다. 취소, 새 차수, 결과 발표로 더 투찰할 수 없는 공고는 null이다. */
    val closesAt: OffsetDateTime?,
    val estimatedPrice: Long?,
    val lowerLimitRate: BigDecimal?,
    /** 공사의 A값 합계. A값이 없거나 공사가 아닌 공고는 0, 있는지 아직 확인하지 못한 공사는 null이다. */
    val aValue: BigDecimal?,
    /** 투찰할 수 있는 입찰분류마다의 기초금액. 공사는 분류가 없어 하나뿐이다. 아직 공개되지 않은 분류는 null이다. */
    val baseAmounts: List<BaseAmount?>,
) {
    data class BaseAmount(
        /** 0원으로 저장된 금액은 아직 공개되지 않은 것이므로 null이다. 이때도 예비가격 범위는 있을 수 있다. */
        val amount: BigDecimal?,
        val pureConstructionCost: BigDecimal?,
        /** 예비가격 범위의 시작과 끝(기초금액 대비 %). 예: -3, 3 */
        val reservePriceRangeBeginRate: BigDecimal?,
        val reservePriceRangeEndRate: BigDecimal?,
    )
}

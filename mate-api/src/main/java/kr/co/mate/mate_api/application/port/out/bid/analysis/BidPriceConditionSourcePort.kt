package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal

/** 투찰금액을 계산할 때 쓰는 공고의 저장값을 읽는다. */
fun interface BidPriceConditionSourcePort {
    /**
     * 저장된 값을 고치거나 추정하지 않고 돌려준다.
     *
     * @param bidNoticeId 공고 ID
     * @return 공고의 저장값. 공고가 없거나 지워졌으면 null
     */
    fun find(bidNoticeId: Long): BidPriceConditionReadModel?
}

/** 공고 하나의 계산 조건이다. 나라장터가 주지 않은 값은 null이다. */
data class BidPriceConditionReadModel(
    val businessType: BidType,
    val estimatedPrice: Long?,
    val lowerLimitRate: BigDecimal?,
    /** 공사의 A값 합계. A값이 없거나 공사가 아닌 공고는 0, 있는지 아직 확인하지 못한 공사는 null이다. */
    val aValue: BigDecimal?,
    /** 저장된 기초금액. 물품·용역은 입찰분류번호마다 하나씩, 공사는 null 하나로 찾는다. */
    val baseAmounts: Map<String?, BaseAmount>,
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

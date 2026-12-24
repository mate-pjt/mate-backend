package kr.co.mate.mate_api.application.port.input.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal

/** 투찰금액을 계산할 때 공고에서 가져올 값을 조회한다. */
fun interface BidPriceConditionQueryUseCase {
    /**
     * 공고가 공개한 계산 조건을 한 번에 돌려준다.
     *
     * @param bidNoticeId 공개된 공고 ID
     * @return 아직 공개되지 않았거나 하나로 정할 수 없는 값은 null이다. 사용자가 계산기에 직접 넣는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException ID가 양수가 아니면 입력 오류, 공개된 공고가 아니면 조회 대상 없음
     */
    fun getConditions(bidNoticeId: Long): BidPriceConditionResult
}

/** 투찰금액 = (기초금액 × 사정률 − A값) × 낙찰하한율 + A값에 넣을 공고의 값이다. 금액은 원 단위다. */
data class BidPriceConditionResult(
    val businessType: BidType,
    /** 물품·용역은 입찰분류마다 따로 투찰한다. 기초금액과 예비가격 범위는 모든 분류에 공개됐고 서로 같을 때만 있다. */
    val baseAmount: BigDecimal?,
    val estimatedPrice: Long?,
    /** 낙찰하한율(%). 0으로 저장된 공고는 하한율을 모르는 것이므로 null이다. */
    val lowerLimitRate: BigDecimal?,
    /** 하한율을 곱하지 않고 그대로 더하는 공사 보험료 등의 합계. 공사가 아니거나 A값이 없는 공고는 0이다. */
    val aValue: BigDecimal?,
    /** 기초금액에 든 순공사원가. 공사에만 있다. */
    val pureConstructionCost: BigDecimal?,
    /** 예비가격을 만드는 범위의 시작과 끝(기초금액 대비 %). 공고가 공개한 그대로다. 예: -2.5와 2.5 */
    val reservePriceRangeBeginRate: BigDecimal?,
    val reservePriceRangeEndRate: BigDecimal?,
)

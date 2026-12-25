package kr.co.mate.mate_api.application.port.input.bid.analysis

import kr.co.mate.mate_api.domain.bidanalysis.BidMinimumAmount
import java.math.BigDecimal

/** 끝난 개찰을 예비가격 추첨의 모든 조합으로 다시 계산해, 각 투찰금액이 얼마나 유리했는지 보여 준다. */
interface BidOpeningAnalysisQueryUseCase {
    /**
     * 회차 전체의 탈락선, 1순위 업체, 사정률 구간별 분포를 계산한다.
     *
     * @param query 공고와 그 공고의 개찰 결과 회차
     * @return 계산할 수 없는 회차도 오류가 아니라 이유(status)를 담아 돌려준다.
     * @throws kr.co.mate.mate_api.global.exception.MateException ID가 양수가 아니면 입력 오류, 공개된 공고의 회차가 아니면 조회 대상 없음
     */
    fun getSummary(query: BidOpeningQuery): BidOpeningSummaryResult
}

/** 분석할 개찰 회차를 고른다. */
data class BidOpeningQuery(
    val bidNoticeId: Long,
    val bidResultId: Long,
)

/** 회차를 계산할 수 있는지와, 없다면 무엇이 빠졌는지다. */
enum class BidOpeningAnalysisStatus {
    AVAILABLE,

    /** 예비가격 15개나 예정가격이 공개되지 않았다. 예비가격 추첨을 쓰지 않는 공고도 여기에 든다. */
    RESERVE_PRICE_MISSING,

    /** 가격으로 겨룬 업체가 아직 없다. */
    PARTICIPANT_MISSING,

    /** 공고에 낙찰하한율이 없다. */
    LOWER_LIMIT_MISSING,

    /** 공사의 A값을 확인하지 못했다. A값 없이 계산하면 열에 아홉은 실제 1순위와 달라 계산하지 않는다. */
    A_VALUE_UNKNOWN,

    /**
     * 계산한 1순위가 나라장터 개찰 결과와 다르거나 발표된 1순위가 없어 맞춰 볼 수 없다. 예비가격이 기초금액만큼 벌어진 회차도 여기에 든다.
     * 다른 숫자도 믿을 수 없다.
     */
    RESULT_MISMATCH,
}

/** 개찰 회차 하나의 분석 요약이다. */
data class BidOpeningSummaryResult(
    val status: BidOpeningAnalysisStatus,
    /** status가 AVAILABLE일 때만 있다. */
    val competition: BidCompetitionResult?,
    /** status가 AVAILABLE일 때만 있다. */
    val draw: BidReservePriceDrawResult?,
)

/** 예비가격 15개와, 실제 예정가격이 나올 수 있던 가격들 사이에서 놓인 자리다. 비율은 모두 기초금액 대비 %다. */
data class BidReservePriceDrawResult(
    /** 번호 순서대로 놓은 예비가격 15개 */
    val reservePrices: List<BidReservePriceResult>,
    /** 예비가격 15개 평균의 비율 */
    val averageRate: BigDecimal,
    /** 실제보다 낮은 예정가격이 나오는 조합 수. 이 조합과 같은 조합을 뺀 나머지는 모두 실제보다 높다. */
    val lowerCombinationCount: Int,
    /** 실제와 똑같은 예정가격이 나오는 조합 수 */
    val sameCombinationCount: Int,
    /** 나올 수 있던 가장 낮은 예정가격과 가장 높은 예정가격의 비율 */
    val lowestRate: BigDecimal,
    val highestRate: BigDecimal,
)

/** 예비가격 하나다. */
data class BidReservePriceResult(
    val number: Int,
    val price: BigDecimal,
    val rate: BigDecimal,
    /** 예정가격을 정한 네 개에 들었는지 */
    val isDrawn: Boolean,
    /** 참여업체들이 이 번호를 고른 횟수. 공개되지 않으면 null이다. */
    val drawCount: Int?,
)

/** 가격으로 겨룬 업체 전체의 결과다. */
data class BidCompetitionResult(
    val baseAmount: BigDecimal,
    val plannedPrice: BigDecimal,
    /** 예정가격이 기초금액의 몇 %인지 */
    val plannedPriceRate: BigDecimal,
    val lowerLimitRate: BigDecimal,
    val aValue: BigDecimal,
    /** 실제 예정가격에서의 탈락선. 이 금액부터 1순위 업체의 금액까지가 1순위가 될 수 있던 가격 폭이다. */
    val minimumAmount: BidMinimumAmount,
    val companyCount: Int,
    val belowMinimumCompanyCount: Int,
    /** 나라장터 발표와 금액이 같다고 확인한 1순위 업체. 탈락선과 예정가격 사이에 아무도 없으면 null이다. */
    val firstPlace: BidOpeningCompanyResult?,
    /** 1순위 확률이 가장 높았던 업체. 같은 금액을 낸 업체끼리는 조합을 나눠 가지므로 조합 수가 가장 많은 업체와 다를 수 있다. */
    val mostFavorable: BidOpeningCompanyResult,
    /** 예정가격 후보가 있는 범위를 0.1%p씩 나눈 분포. 낮은 구간부터 온다. */
    val rateZones: List<BidRateZoneResult>,
    val companyCountBelowZones: Int,
    val companyCountAboveZones: Int,
)

/** 사정률 0.1%p 구간 하나다. 시작 값을 포함하고 끝 값은 다음 구간에 든다. */
data class BidRateZoneResult(
    val fromRate: BigDecimal,
    /** 이 구간의 예정가격이 나오는 조합 수 */
    val plannedPriceCombinationCount: Int,
    /** 투찰 사정률이 이 구간인 업체 수 */
    val companyCount: Int,
    /** 이 구간 업체들의 1순위 조합 합계. 같은 금액을 낸 업체들의 몫은 한 번만 더한다. */
    val firstPlaceCombinationCount: Int,
)

/** 투찰금액이 실제 예정가격에서 어디에 놓였는지다. */
enum class BidAmountPosition {
    /** 탈락선 이상, 예정가격 이하 */
    ELIGIBLE,
    BELOW_MINIMUM,
    ABOVE_PLANNED_PRICE,
}

/** 업체 하나의 실제 결과와, 추첨이 달랐다면 1순위였을 조합 수다. */
data class BidOpeningCompanyResult(
    /** 나라장터 개찰 순위. 탈락한 업체는 null이다. */
    val openingRank: Int?,
    /** 이 업체의 투찰 성적을 볼 때 쓰는 ID. 사업자번호가 없거나 아직 개찰 분석을 저장하지 않은 업체는 null이다. */
    val bidderId: Int?,
    val companyName: String?,
    val ceoName: String?,
    val bidAmount: BigDecimal,
    /** 탈락선이 투찰금액과 같아지는 예정가격의 기초금액 대비 비율(%). 실제 예정가격의 비율보다 낮으면 하한선 미달이다. */
    val bidRate: BigDecimal,
    val position: BidAmountPosition,
    /** 탈락선에 못 미친 업체 중 탈락선에 가까운 순서(1부터). 못 미친 업체가 아니면 null이다. */
    val belowMinimumOrder: Int?,
    /** 1,365개 조합 중 이 금액이 1순위가 되는 조합 수 */
    val combinationCount: Int,
    /** 이 업체를 포함해 같은 금액을 낸 업체 수 */
    val sameAmountCompanyCount: Int,
    /** 이 업체가 1순위가 될 확률(0~1). 같은 금액을 낸 업체끼리는 똑같이 나눈다. */
    val firstPlaceProbability: BigDecimal,
    /** 모든 업체의 확률이 같을 때와 비교한 배율. 1보다 크면 평균보다 유리한 금액이었다. */
    val averageMultiple: BigDecimal,
    val resultRemark: String?,
)

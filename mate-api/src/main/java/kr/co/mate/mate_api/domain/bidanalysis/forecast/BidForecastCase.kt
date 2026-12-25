package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kotlin.math.log10
import kotlin.math.round

/** 예측에 쓰는 공고의 조건이다. 개찰 전에 누구나 볼 수 있는 값만 담는다. */
data class BidForecastCase(
    val bidType: BidType,
    /** 예비가격 범위. ±2%면 2, ±3%면 3 */
    val reservePriceRange: Int,
    /** 낙찰하한율(%) */
    val lowerLimitRate: Double,
    val successfulBidMethod: String?,
    val orderingRegionId: Long?,
    val isLocalRestricted: Boolean,
    /** 참가할 수 있는 업종과 지역. 정렬해서 이은 값이라 조건이 같으면 같다. 제한이 없으면 null이다. */
    val industries: String?,
    val regions: String?,
    /** 기초금액(원) */
    val baseAmount: Double,
    val hasAValue: Boolean,
) {
    /** 참여 수가 비슷할 공고를 묶는 다섯 가지 기준이다. */
    internal fun companyCountKeys(): List<String> =
        listOf(
            "하한율|$bidType|${lowerLimitRate.roundedToHalf()}|$isLocalRestricted",
            "발주지역|$bidType|$orderingRegionId|$isLocalRestricted",
            "업종|$bidType|$industries",
            "업종과 지역|$bidType|$industries|$regions",
            "지역과 금액|$bidType|$regions|${round(log10(baseAmount) * 2)}",
        )

    /** 업체가 투찰하는 자리가 비슷할 공고를 묶는 기준이다. 넓은 기준부터 좁은 기준까지 놓는다. */
    internal fun curveKeys(): List<String> {
        val sameRange = "$bidType|$reservePriceRange"
        val sameLimit = "$sameRange|${lowerLimitRate.roundedToHalf()}"
        return listOf(sameRange, sameLimit, "$sameLimit|${method()}")
    }

    /** 낙찰자 결정 방법은 이름이 길고 다양하므로 투찰 전략이 갈리는 셋으로만 나눈다. */
    private fun method(): String {
        val name = successfulBidMethod.orEmpty().substringBefore('-')
        return listOf("적격", "소액").firstOrNull { it in name } ?: "그 밖"
    }

    private fun Double.roundedToHalf(): Double = round(this * 2) / 2
}

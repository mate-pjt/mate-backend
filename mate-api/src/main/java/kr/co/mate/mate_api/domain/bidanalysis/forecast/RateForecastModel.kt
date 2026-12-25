package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.Instant

/** 지난 개찰로 배운 모델이다. 만든 뒤에는 바뀌지 않는다. */
class RateForecastModel internal constructor(
    private val companyCounts: CompanyCountModel,
    private val curves: SimilarOpeningCurves,
    /** 지난 예측이 실제보다 높거나 낮았던 만큼 1순위 확률에 곱하는 값. 없는 업무는 1이다. */
    private val calibrations: Map<BidType, Double>,
    private val learnedFrom: Instant,
    private val learnedUntil: Instant,
) {
    /**
     * 이 공고에서 1순위 확률이 가장 높은 사정률을 찾는다.
     *
     * @param case 공고의 조건
     * @return 같은 업무나 예비가격 범위의 지난 개찰이 모자라면 null
     */
    fun forecast(case: BidForecastCase): RateForecast? {
        val companyCount = companyCounts.predict(case) ?: return null
        val curve = curves.average(case, companyCount) ?: return null
        val calibration = calibrations[case.bidType] ?: 1.0
        val best = curve.firstPlaceChances.indices.maxBy { curve.firstPlaceChances[it] }
        val chances = DoubleArray(curve.firstPlaceChances.size) { (curve.firstPlaceChances[it] * calibration).coerceAtMost(1.0) }
        return RateForecast(
            recommendedRate = ForecastRates.centerOf(best),
            firstPlaceProbability = chances[best],
            averageProbability = curve.averageProbability,
            companyCount = companyCount.companyCount(),
            companyCountLow = companyCount.companyCount(-EIGHT_IN_TEN),
            companyCountHigh = companyCount.companyCount(EIGHT_IN_TEN),
            similarOpeningCount = curves.similarOpeningCount(case),
            firstPlaceChances = chances,
            companyShares = curve.companyShares,
            learnedFrom = learnedFrom,
            learnedUntil = learnedUntil,
        )
    }

    private companion object {
        /** 정규분포에서 열에 여덟이 들어오는 범위의 표준편차 배수 */
        const val EIGHT_IN_TEN = 1.28
    }
}

/** 공고 하나의 예측이다. 확률은 모두 0부터 1까지다. */
class RateForecast(
    /** 1순위 확률이 가장 높은 칸의 가운데 사정률(%) */
    val recommendedRate: Double,
    val firstPlaceProbability: Double,
    /** 참여 업체가 1순위를 똑같이 나눠 가진다고 볼 때의 확률. 한 곳이 더 참여한 것으로 센다. */
    val averageProbability: Double,
    val companyCount: Int,
    /** 실제 참여 수가 열에 여덟 번 들어오는 범위 */
    val companyCountLow: Int,
    val companyCountHigh: Int,
    /** 업무, 예비가격 범위, 낙찰하한율이 같은 지난 개찰 수 */
    val similarOpeningCount: Int,
    /** 97%부터 0.05%p씩 나눈 칸마다의 1순위 확률 */
    val firstPlaceChances: DoubleArray,
    /** 97%부터 0.1%p씩 나눈 구간마다 업체가 투찰할 비율 */
    val companyShares: DoubleArray,
    val learnedFrom: Instant,
    /** 배운 개찰은 모두 이 시각 전에 열렸다. */
    val learnedUntil: Instant,
) {
    /** 조건이 같은 개찰이 적으면 다른 조건의 평균을 되풀이할 뿐이라 알려 주지 않는다. */
    val isReliable: Boolean get() = similarOpeningCount >= MINIMUM_SIMILAR_OPENINGS

    companion object {
        const val MINIMUM_SIMILAR_OPENINGS = 30

        /** 비슷한 개찰이 하나도 없어 예측하지 못했다는 표시다. [isReliable]이 아니므로 보여 주지 않는다. */
        fun none(at: Instant): RateForecast {
            val (chances, shares) = DoubleArray(ForecastRates.CHANCE_COUNT) to DoubleArray(ForecastRates.ZONE_COUNT)
            return RateForecast(100.0, 0.0, 0.0, 0, 0, 0, 0, chances, shares, at, at)
        }
    }
}

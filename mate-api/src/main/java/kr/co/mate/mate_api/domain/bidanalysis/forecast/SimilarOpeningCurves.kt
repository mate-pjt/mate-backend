package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastRates.CHANCE_COUNT
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastRates.ZONE_COUNT
import kotlin.math.abs

/**
 * 조건과 참여 수가 비슷한 지난 개찰끼리 사정률 곡선을 모아 평균한다.
 *
 * 참여 수가 많을수록 유리한 사정률은 높아지고 1순위 확률은 낮아지므로 참여 수도 나눠 모은다. 조건을 많이 맞춘 묶음일수록 이 공고와
 * 닮았지만 개찰이 적으므로, 조건을 덜 맞춘 묶음의 평균을 조금 섞는다.
 */
internal class SimilarOpeningCurves private constructor(
    private val groups: HashMap<String, List<Sum>>,
) {
    constructor() : this(HashMap())

    /** 칸마다의 1순위 확률, 구간마다의 업체 비율, 업체 평균의 1순위 확률을 차례로 이어 더한 값이다. */
    private class Sum(
        val values: DoubleArray = DoubleArray(CHANCE_COUNT + ZONE_COUNT + 1),
        var count: Int = 0,
    )

    /**
     * 끝난 개찰 하나를 더한다.
     *
     * @param case 공고의 조건
     * @param bidRates 참여 업체의 투찰 사정률(%). 한 곳 이상이고 낮은 값부터다.
     */
    fun add(
        case: BidForecastCase,
        bidRates: DoubleArray,
    ) {
        val distribution = PlannedPriceDistribution.of(case.reservePriceRange)
        val curve =
            ForecastRates.firstPlaceChances(bidRates, distribution) + ForecastRates.companyShares(bidRates) + 1.0 / (bidRates.size + 1)
        val bucket = BUCKET_STARTS.indexOfLast { it <= bidRates.size }
        for (key in case.curveKeys()) {
            val sum = groups.getOrPut(key) { List(BUCKET_STARTS.size) { Sum() } }[bucket]
            for (index in curve.indices) sum.values[index] += curve[index]
            sum.count++
        }
    }

    fun copy() =
        SimilarOpeningCurves(
            groups.mapValuesTo(HashMap()) { (_, sums) -> sums.map { Sum(it.values.copyOf(), it.count) } },
        )

    /** @return 업무, 예비가격 범위, 낙찰하한율이 같은 지난 개찰 수 */
    fun similarOpeningCount(case: BidForecastCase): Int = groups[case.curveKeys()[1]].orEmpty().sumOf { it.count }

    /**
     * 참여 수마다의 평균 곡선을 그만큼 참여할 확률로 섞는다.
     *
     * @param case 예측할 공고의 조건
     * @param companyCount 예측한 참여 수
     * @return 업무와 예비가격 범위가 같은 개찰이 모자라면 null
     */
    fun average(
        case: BidForecastCase,
        companyCount: CompanyCountPrediction,
    ): RateCurve? {
        val widest = groups[case.curveKeys().first()] ?: return null
        val enough = widest.indices.filter { widest[it].count >= MINIMUM_COUNT }
        if (enough.isEmpty()) return null
        val narrower = case.curveKeys().drop(1).mapNotNull { groups[it] }
        val mixed = DoubleArray(CHANCE_COUNT + ZONE_COUNT + 1)
        companyCount.chances(BUCKET_STARTS).forEachIndexed { bucket, chance ->
            // 개찰이 모자란 참여 수는 가장 가까운 참여 수의 평균에서 시작한다.
            val nearest = widest[enough.minBy { abs(it - bucket) }]
            val wide = DoubleArray(mixed.size) { nearest.values[it] / nearest.count }
            val average =
                narrower.map { it[bucket] }.fold(wide) { wider, sum ->
                    DoubleArray(mixed.size) { (sum.values[it] + PRIOR_COUNT * wider[it]) / (sum.count + PRIOR_COUNT) }
                }
            for (index in mixed.indices) mixed[index] += chance * average[index]
        }
        return RateCurve(
            firstPlaceChances = mixed.copyOfRange(0, CHANCE_COUNT),
            companyShares = mixed.copyOfRange(CHANCE_COUNT, CHANCE_COUNT + ZONE_COUNT),
            averageProbability = mixed.last(),
        )
    }

    private companion object {
        /** 참여 수 구간마다의 가장 적은 참여 수. 구간마다 두 배 안팎으로 넓어진다. */
        private val BUCKET_STARTS = listOf(1, 2, 3, 5, 8, 13, 22, 37, 63, 110, 190, 330, 600, 1200)
        const val MINIMUM_COUNT = 10
        const val PRIOR_COUNT = 15.0
    }
}

/** 사정률마다의 1순위 확률과 업체 비율이다. */
internal class RateCurve(
    val firstPlaceChances: DoubleArray,
    val companyShares: DoubleArray,
    val averageProbability: Double,
)

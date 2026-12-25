package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import kotlin.math.exp
import kotlin.math.floor

/** 예측이 다루는 사정률 97%부터 103%까지를 나누는 칸과, 개찰 하나에서 칸마다의 값을 구하는 방법이다. */
object ForecastRates {
    const val FIRST_RATE = 97.0

    /** 1순위 확률은 0.05%p씩 120칸으로 본다. */
    const val CHANCE_WIDTH = 0.05
    const val CHANCE_COUNT = 120

    /** 업체 비율은 0.1%p씩 60구간으로 본다. */
    const val ZONE_WIDTH = 0.1
    const val ZONE_COUNT = 60

    /** 칸 하나를 0.01%p 간격의 다섯 점으로 평균한다. 업체는 어림수에 몰리므로 점을 살짝 비껴 둔다. */
    private const val POINTS_PER_CHANCE = 5
    private const val POINT_WIDTH = 0.01
    private const val POINT_OFFSET = 0.0037

    /** 이웃한 칸을 섞는 폭(칸)과, 섞는 가장 먼 칸이다. */
    private const val SMOOTHING_WIDTH = 3.0
    private const val SMOOTHING_REACH = 9
    private const val FLOATING_ERROR = 1e-6
    private val SMOOTHING_WEIGHTS: List<Double> =
        (-SMOOTHING_REACH..SMOOTHING_REACH)
            .map { exp(-(it / SMOOTHING_WIDTH) * (it / SMOOTHING_WIDTH) / 2) }
            .let { weights -> weights.map { it / weights.sum() } }

    /** @return 1순위 확률 칸의 가운데 사정률(%) */
    fun centerOf(cell: Int): Double = FIRST_RATE + CHANCE_WIDTH * (cell + 0.5)

    /**
     * 이 개찰에 한 곳이 더 참여했다면 1순위가 됐을 확률을 구한다.
     *
     * 예정가격은 추첨 전이라 모르는 것으로 본다. 바로 아래 업체는 하한선에 못 미치고 이 사정률은 넘기는 예정가격이 뽑혀야 1순위다.
     * 다른 업체가 모두 떨어지고 혼자 남는 추첨도 센다. 넷째 자리까지 저장한 사정률이 같으면 누가 몇십 원 싼지 알 수 없어 똑같이 나눈다.
     *
     * @param rate 더 참여한 곳의 투찰 사정률(%)
     * @param bidRates 실제 참여 업체의 투찰 사정률(%). 낮은 값부터다.
     * @param distribution 예정가격의 확률분포
     */
    fun firstPlaceChance(
        rate: Double,
        bidRates: DoubleArray,
        distribution: PlannedPriceDistribution,
    ): Double {
        // 같은 사정률이 없으면 끼워 넣을 자리를 음수로 바꿔 알려 준다.
        val place = bidRates.binarySearch(rate)
        val nextLower = if (place >= 0) bidRates.lastOrNull { it < rate } else bidRates.getOrNull(-place - 2)
        val nextLowerSurvives = nextLower?.let(distribution::probabilityAtMost) ?: 0.0
        val sameRateCount = if (place >= 0) bidRates.count { it == rate } else 0
        return (distribution.probabilityAtMost(rate) - nextLowerSurvives) / (sameRateCount + 1)
    }

    /** @return 칸마다의 1순위 확률. 우연히 튀는 칸을 눌러 주려고 이웃한 칸과 가우시안 무게로 섞는다. */
    fun firstPlaceChances(
        bidRates: DoubleArray,
        distribution: PlannedPriceDistribution,
    ): DoubleArray {
        val chances =
            DoubleArray(CHANCE_COUNT) { cell ->
                (0 until POINTS_PER_CHANCE).sumOf { point ->
                    val rate = FIRST_RATE + (cell * POINTS_PER_CHANCE + point) * POINT_WIDTH + POINT_OFFSET
                    firstPlaceChance(rate, bidRates, distribution)
                } / POINTS_PER_CHANCE
            }
        return DoubleArray(CHANCE_COUNT) { cell ->
            SMOOTHING_WEIGHTS.withIndex().sumOf { (index, weight) ->
                weight * chances[(cell + index - SMOOTHING_REACH).coerceIn(0, CHANCE_COUNT - 1)]
            }
        }
    }

    /** @return 구간마다의 업체 비율. 97%보다 낮거나 103% 이상인 업체는 끝 구간에 넣는다. */
    fun companyShares(bidRates: DoubleArray): DoubleArray {
        val shares = DoubleArray(ZONE_COUNT)
        for (rate in bidRates) {
            val zone = floor((rate - FIRST_RATE) / ZONE_WIDTH + FLOATING_ERROR).coerceIn(0.0, ZONE_COUNT - 1.0)
            shares[zone.toInt()] += 1.0 / bidRates.size
        }
        return shares
    }
}

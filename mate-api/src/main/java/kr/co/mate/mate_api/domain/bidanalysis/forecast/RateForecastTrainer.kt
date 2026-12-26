package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * 지난 개찰을 열린 순서대로 배운다.
 *
 * 어느 개찰을 예측할 때는 그 개찰이 열린 주의 월요일 전까지만 배운 모델을 쓴다. 그래서 지난 개찰의 예측에도 그 개찰 뒤의 결과가
 * 섞이지 않고, 한 주의 예측이 실제보다 높았는지 낮았는지를 다음 주부터 바로잡을 수 있다. 투찰을 그 월요일보다 먼저 마감한 개찰은
 * 마감 뒤의 결과까지 배웠을 수 있어, 예측을 개찰에 넣어 보기 전에 [RateForecast.learnedUntil]로 가려낸다.
 */
class RateForecastTrainer {
    private val companyCounts = CompanyCountModel.History()
    private val curves = SimilarOpeningCurves()
    private val calibrations = HashMap<BidType, Double>()
    private val scores = HashMap<BidType, Score>()
    private var learnedFrom: Instant = Instant.MAX

    /** 배운 개찰은 모두 이 시각 전에 열렸다. 개찰 결과는 늦게 들어오므로 배우는 시각보다 며칠에서 몇 주까지 이르다. */
    private var learnedUntil: Instant = Instant.MIN
    private var weekModel: RateForecastModel? = null

    /** 배우고 있는 주가 끝나는 시각 */
    private var nextMonday: Instant = Instant.MIN

    /** 한 주의 예측 확률과, 같은 개찰에서 실제로 나온 확률을 더한 값이다. */
    private class Score {
        var openingCount = 0
        var predicted = 0.0
        var actual = 0.0
    }

    /**
     * 다음 개찰을 배운다.
     *
     * @param openedAt 개찰일시. 앞서 배운 개찰보다 빠르면 안 된다.
     * @param case 공고의 조건
     * @param bidRates 참여 업체의 투찰 사정률(%). 한 곳 이상이고 낮은 값부터다.
     * @return 이 개찰이 열린 주의 월요일 전까지 배운 것으로 만든 예측. 자료가 모자라면 null
     */
    fun learn(
        openedAt: Instant,
        case: BidForecastCase,
        bidRates: DoubleArray,
    ): RateForecast? {
        if (openedAt >= nextMonday) {
            calibrate()
            weekModel = toModel()
            val monday = openedAt.atZone(KOREA).toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            nextMonday = monday.atStartOfDay(KOREA).toInstant()
        }
        val forecast = weekModel?.forecast(case)
        if (forecast != null) score(forecast, case, bidRates)
        learnedFrom = minOf(learnedFrom, openedAt)
        learnedUntil = openedAt.plusSeconds(1)
        companyCounts.add(case, bidRates.size)
        curves.add(case, bidRates)
        return forecast
    }

    /**
     * 배운 개찰을 모두 쓰는 모델을 만든다.
     *
     * @param now 지금 시각. 마지막으로 배운 주가 끝났으면 그 주의 예측이 어긋난 만큼도 고친다.
     * @return 개찰이 모자라면 null
     */
    fun finish(now: Instant): RateForecastModel? {
        if (now >= nextMonday) calibrate()
        return toModel()
    }

    private fun toModel(): RateForecastModel? =
        companyCounts.toModel()?.let { RateForecastModel(it, curves.copy(), calibrations.toMap(), learnedFrom, learnedUntil) }

    private fun score(
        forecast: RateForecast,
        case: BidForecastCase,
        bidRates: DoubleArray,
    ) {
        val score = scores.getOrPut(case.bidType) { Score() }
        score.openingCount++
        score.predicted += forecast.firstPlaceProbability
        score.actual +=
            ForecastRates.firstPlaceChance(forecast.recommendedRate, bidRates, PlannedPriceDistribution.of(case.reservePriceRange))
    }

    /** 끝난 주의 예측이 어긋난 만큼 다음 주의 확률을 고친다. 개찰이 적은 주는 우연이 크므로 그대로 둔다. */
    private fun calibrate() {
        for ((bidType, score) in scores.filterValues { it.openingCount >= MINIMUM_SCORED_COUNT }) {
            calibrations[bidType] = ((calibrations[bidType] ?: 1.0) * score.actual / score.predicted).coerceIn(LOWEST, HIGHEST)
        }
        scores.clear()
    }

    private companion object {
        private val KOREA = ZoneId.of("Asia/Seoul")
        const val MINIMUM_SCORED_COUNT = 100
        const val LOWEST = 0.7
        const val HIGHEST = 1.5
    }
}

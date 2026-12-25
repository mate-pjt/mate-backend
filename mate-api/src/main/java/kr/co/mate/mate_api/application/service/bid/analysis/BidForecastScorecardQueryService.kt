package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastScoreReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastScoreReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ScoredOpeningReadModel
import kr.co.mate.mate_api.domain.bidanalysis.BidAmountOutcome
import kr.co.mate.mate_api.domain.bidanalysis.FirstPlaceExpectation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime

/** 업무, 달, 주, 확률 구간마다 더해 둔 값을 화면이 견주는 묶음으로 다시 더한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidForecastScorecardQueryService(
    private val scores: BidForecastScoreReadPort,
    private val clock: Clock,
) : BidForecastScorecardQueryUseCase {
    override fun getScorecard(): BidForecastScorecardResult {
        val openedFrom = clock.startOfMonthBefore(PAST_MONTHS)
        val groups = scores.summarize(openedFrom, PROBABILITY_EDGES)
        if (groups.isEmpty()) return EMPTY
        return BidForecastScorecardResult(
            summary = summaryOf(groups, openedFrom),
            byType = groups.groupBy { it.bidType }.map { (_, group) -> typeScoreOf(group) }.sortedByDescending { it.openingCount },
            byMonth = groups.groupBy { it.month }.map { (_, group) -> monthScoreOf(group) }.sortedBy { it.month },
            byWeek = groups.groupBy { it.weekStart }.map { (_, group) -> weekScoreOf(group) }.sortedBy { it.weekStart },
            calibration = groups.groupBy { it.probabilityBand }.toSortedMap().map { (_, group) -> calibrationOf(group) },
            recent = scores.findRecent(openedFrom, RECENT_COUNT).map { it.toResult() },
        )
    }

    private fun summaryOf(
        groups: List<ForecastScoreReadModel>,
        openedFrom: OffsetDateTime,
    ): BidForecastScorecardResult.Summary {
        val openingCount = groups.sumOf { it.openingCount }
        val expectation = groups.map { it.expectation }.total()
        val actual = groups.map { it.actualExpectation }.total()
        return BidForecastScorecardResult.Summary(
            from = groups.minOf { it.period.firstOpenedAt }.toKoreanDate(),
            to = groups.maxOf { it.period.lastOpenedAt }.toKoreanDate(),
            openingCount = openingCount,
            backtestOpeningCount = groups.sumOf { it.backtestCount },
            expectedFirstPlaceCount = expectation.expectedCount.rounded(COUNT_SCALE),
            averageFirstPlaceCount = expectation.averageCount.rounded(COUNT_SCALE),
            averageMultiple = expectation.averageMultiple.rounded(MULTIPLE_SCALE),
            firstPlaceCount = groups.sumOf { it.firstPlaceCount },
            actualFirstPlaceMultiple = if (actual.averageCount > 0) actual.averageMultiple.rounded(MULTIPLE_SCALE) else null,
            companyCountErrorRatio = requireNotNull(scores.findCompanyCountErrorRatio(openedFrom)).rounded(MULTIPLE_SCALE),
            companyCountCoverage = groups.shareOf(openingCount) { it.companyCountInRange },
        )
    }

    private fun typeScoreOf(groups: List<ForecastScoreReadModel>): BidForecastScorecardResult.TypeScore {
        val openingCount = groups.sumOf { it.openingCount }
        return BidForecastScorecardResult.TypeScore(
            bidType = groups.first().bidType,
            openingCount = openingCount,
            averageMultiple = groups.averageMultiple(),
            belowMinimumShare = groups.shareOf(openingCount) { it.belowMinimumCount },
            topTenShare = groups.shareOf(openingCount) { it.topTenCount },
        )
    }

    private fun monthScoreOf(groups: List<ForecastScoreReadModel>): BidForecastScorecardResult.MonthScore {
        val openingCount = groups.sumOf { it.openingCount }
        val actualCount = groups.sumOf { it.actualFirstPlaceCount }
        return BidForecastScorecardResult.MonthScore(
            month = groups.first().month,
            openingCount = openingCount,
            averageMultiple = groups.averageMultiple(),
            betterThanFirstPlaceShare = if (actualCount > 0) groups.shareOf(actualCount) { it.betterThanActualCount } else null,
            belowMinimumShare = groups.shareOf(openingCount) { it.belowMinimumCount },
            topTenShare = groups.shareOf(openingCount) { it.topTenCount },
        )
    }

    private fun weekScoreOf(groups: List<ForecastScoreReadModel>) =
        BidForecastScorecardResult.WeekScore(groups.first().weekStart, groups.sumOf { it.openingCount }, groups.averageMultiple())

    private fun calibrationOf(groups: List<ForecastScoreReadModel>): BidForecastScorecardResult.Calibration {
        val band = groups.first().probabilityBand
        return BidForecastScorecardResult.Calibration(
            fromProbability = PROBABILITY_EDGES.getOrElse(band - 1) { BigDecimal.ZERO },
            toProbability = PROBABILITY_EDGES.getOrNull(band),
            openingCount = groups.sumOf { it.openingCount },
            predictedCount = groups.sumOf { it.predictedCount }.rounded(COUNT_SCALE),
            expectedCount = groups.sumOf { it.expectation.expectedCount }.rounded(COUNT_SCALE),
            actualCount = groups.sumOf { it.firstPlaceCount },
        )
    }

    private fun ScoredOpeningReadModel.toResult(): BidForecastScorecardResult.ScoredOpening {
        val standing = outcome.standing
        return BidForecastScorecardResult.ScoredOpening(
            bidNoticeId = bidNoticeId,
            openedOn = openedAt.toKoreanDate(),
            noticeName = noticeName,
            companyCount = outcome.companyCount,
            forecastRate = standing.rate,
            forecastAmount = outcome.bidAmount,
            plannedPriceRate = plannedPriceRate,
            position = standing.position,
            openingRank = standing.openingRank,
            sameAmountCompanyCount = standing.sameAmountCompanyCount,
            averageMultiple =
                BidAmountOutcome(standing.combinationCount, standing.sameAmountCompanyCount).averageMultiple(outcome.companyCount + 1),
        )
    }

    private fun List<ForecastScoreReadModel>.averageMultiple(): BigDecimal =
        map { it.expectation }.total().averageMultiple.rounded(MULTIPLE_SCALE)

    private fun List<FirstPlaceExpectation>.total() = FirstPlaceExpectation(sumOf { it.expectedCount }, sumOf { it.averageCount })

    private fun List<ForecastScoreReadModel>.shareOf(
        openingCount: Int,
        count: (ForecastScoreReadModel) -> Int,
    ): BigDecimal = (sumOf(count).toDouble() / openingCount).rounded(SHARE_SCALE)

    private companion object {
        /** 이번 달과 견줄 지난달의 수. 모델이 매일 다시 배우므로 더 오래된 성적은 지금과 다를 수 있다. */
        const val PAST_MONTHS = 3L
        const val RECENT_COUNT = 10
        const val COUNT_SCALE = 4
        const val MULTIPLE_SCALE = 2
        const val SHARE_SCALE = 6

        private val EMPTY = BidForecastScorecardResult(null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

        /** 예측한 1순위 확률의 구간을 나누는 값. 업체 100곳, 33곳, 17곳이 겨룰 때의 평균 확률과 비슷하다. */
        private val PROBABILITY_EDGES = listOf(BigDecimal("0.01"), BigDecimal("0.03"), BigDecimal("0.06"))
    }
}

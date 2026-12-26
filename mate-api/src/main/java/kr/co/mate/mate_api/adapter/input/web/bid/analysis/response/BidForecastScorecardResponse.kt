package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.LocalDate

/** AI 투찰가의 성적이다. 비율(share)과 확률은 0부터 1까지, 사정률(rate)은 %다. */
data class BidForecastScorecardResponse(
    val summary: Summary?,
    val byType: List<TypeScore>,
    val byMonth: List<MonthScore>,
    val byWeek: List<WeekScore>,
    val calibration: List<Calibration>,
    val recent: List<ScoredOpening>,
) {
    data class Summary(
        val from: LocalDate,
        val to: LocalDate,
        val openingCount: Int,
        val backtestOpeningCount: Int,
        val expectedFirstPlaceCount: BigDecimal,
        val averageFirstPlaceCount: BigDecimal,
        val averageMultiple: BigDecimal,
        val firstPlaceCount: Int,
        val actualFirstPlaceMultiple: BigDecimal?,
        val companyCountErrorRatio: BigDecimal,
        val companyCountCoverage: BigDecimal,
    )

    data class TypeScore(
        val bidType: BidType,
        val openingCount: Int,
        val averageMultiple: BigDecimal,
        val belowMinimumShare: BigDecimal,
        val topTenShare: BigDecimal,
    )

    data class MonthScore(
        /** 개찰한 달. 예: 2026-12 */
        val month: String,
        val openingCount: Int,
        val averageMultiple: BigDecimal,
        val betterThanFirstPlaceShare: BigDecimal?,
        val belowMinimumShare: BigDecimal,
        val topTenShare: BigDecimal,
    )

    data class WeekScore(
        val weekStart: LocalDate,
        val openingCount: Int,
        val averageMultiple: BigDecimal,
    )

    data class Calibration(
        val fromProbability: BigDecimal,
        val toProbability: BigDecimal?,
        val openingCount: Int,
        val predictedCount: BigDecimal,
        val expectedCount: BigDecimal,
        val actualCount: Int,
    )

    data class ScoredOpening(
        val bidNoticeId: Long,
        val openedOn: LocalDate,
        val noticeName: String,
        val companyCount: Int,
        val forecastRate: BigDecimal,
        val forecastAmount: BigDecimal,
        val plannedPriceRate: BigDecimal,
        val position: BidAmountPosition,
        val openingRank: Int?,
        val sameAmountCompanyCount: Int,
        val averageMultiple: BigDecimal,
    )
}

/**
 * 모은 성적을 HTTP 응답으로 옮긴다.
 *
 * @receiver AI 투찰가의 성적
 * @return 업체 정보가 없는 응답
 */
fun BidForecastScorecardResult.toResponse() =
    BidForecastScorecardResponse(
        summary = summary?.toResponse(),
        byType =
            byType.map {
                BidForecastScorecardResponse.TypeScore(
                    it.bidType,
                    it.openingCount,
                    it.averageMultiple,
                    it.belowMinimumShare,
                    it.topTenShare,
                )
            },
        byMonth =
            byMonth.map {
                BidForecastScorecardResponse.MonthScore(
                    it.month.toString(),
                    it.openingCount,
                    it.averageMultiple,
                    it.betterThanFirstPlaceShare,
                    it.belowMinimumShare,
                    it.topTenShare,
                )
            },
        byWeek = byWeek.map { BidForecastScorecardResponse.WeekScore(it.weekStart, it.openingCount, it.averageMultiple) },
        calibration =
            calibration.map {
                BidForecastScorecardResponse.Calibration(
                    it.fromProbability,
                    it.toProbability,
                    it.openingCount,
                    it.predictedCount,
                    it.expectedCount,
                    it.actualCount,
                )
            },
        recent = recent.map { it.toResponse() },
    )

private fun BidForecastScorecardResult.Summary.toResponse() =
    BidForecastScorecardResponse.Summary(
        from = from,
        to = to,
        openingCount = openingCount,
        backtestOpeningCount = backtestOpeningCount,
        expectedFirstPlaceCount = expectedFirstPlaceCount,
        averageFirstPlaceCount = averageFirstPlaceCount,
        averageMultiple = averageMultiple,
        firstPlaceCount = firstPlaceCount,
        actualFirstPlaceMultiple = actualFirstPlaceMultiple,
        companyCountErrorRatio = companyCountErrorRatio,
        companyCountCoverage = companyCountCoverage,
    )

private fun BidForecastScorecardResult.ScoredOpening.toResponse() =
    BidForecastScorecardResponse.ScoredOpening(
        bidNoticeId = bidNoticeId,
        openedOn = openedOn,
        noticeName = noticeName,
        companyCount = companyCount,
        forecastRate = forecastRate,
        forecastAmount = forecastAmount,
        plannedPriceRate = plannedPriceRate,
        position = position,
        openingRank = openingRank,
        sameAmountCompanyCount = sameAmountCompanyCount,
        averageMultiple = averageMultiple,
    )

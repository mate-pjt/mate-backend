package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastStatus
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 공고 하나의 AI 투찰가다. status가 AVAILABLE이 아니면 forecast가 null이다. */
data class BidForecastResponse(
    val status: BidForecastStatus,
    val forecast: Forecast?,
) {
    data class Forecast(
        val recommended: Bid,
        val averageProbability: BigDecimal,
        val expectedCompanyCount: Int,
        val expectedCompanyCountLow: Int,
        val expectedCompanyCountHigh: Int,
        val similarOpeningCount: Int,
        val learnedFrom: LocalDate,
        val learnedUntil: LocalDate,
        val generatedAt: OffsetDateTime,
        val zones: List<Zone>,
        val chances: List<Chance>,
        val topZones: List<TopZone>,
    )

    data class Bid(
        val rate: BigDecimal,
        val bidAmount: BigDecimal,
        val firstPlaceProbability: BigDecimal,
        val averageMultiple: BigDecimal,
        val belowMinimumProbability: BigDecimal,
    )

    data class Zone(
        val fromRate: BigDecimal,
        val plannedPriceShare: BigDecimal,
        val companyShare: BigDecimal,
    )

    data class Chance(
        val fromRate: BigDecimal,
        val firstPlaceProbability: BigDecimal,
    )

    data class TopZone(
        val rank: Int,
        val fromRate: BigDecimal,
        val companyShare: BigDecimal,
        val rate: BigDecimal,
        val bidAmount: BigDecimal,
        val firstPlaceProbability: BigDecimal,
        val averageMultiple: BigDecimal,
        val belowMinimumProbability: BigDecimal,
    )
}

/** @return 같은 값을 담은 응답. 유리한 구간에는 1부터 순위를 붙인다. */
fun BidForecastResult.toResponse() = BidForecastResponse(status, detail?.toForecast())

private fun BidForecastResult.Detail.toForecast() =
    BidForecastResponse.Forecast(
        recommended = recommended.toBid(),
        averageProbability = averageProbability,
        expectedCompanyCount = expectedCompanyCount,
        expectedCompanyCountLow = expectedCompanyCountLow,
        expectedCompanyCountHigh = expectedCompanyCountHigh,
        similarOpeningCount = similarOpeningCount,
        learnedFrom = learnedFrom,
        learnedUntil = learnedUntil,
        generatedAt = generatedAt,
        zones = zones.map { BidForecastResponse.Zone(it.fromRate, it.plannedPriceShare, it.companyShare) },
        chances = chances.map { BidForecastResponse.Chance(it.fromRate, it.firstPlaceProbability) },
        topZones = topZones.mapIndexed { index, top -> top.toTopZone(rank = index + 1) },
    )

internal fun BidForecastResult.Bid.toBid() =
    BidForecastResponse.Bid(rate, bidAmount, firstPlaceProbability, averageMultiple, belowMinimumProbability)

private fun BidForecastResult.TopZone.toTopZone(rank: Int) =
    BidForecastResponse.TopZone(
        rank = rank,
        fromRate = zone.fromRate,
        companyShare = zone.companyShare,
        rate = bid.rate,
        bidAmount = bid.bidAmount,
        firstPlaceProbability = bid.firstPlaceProbability,
        averageMultiple = bid.averageMultiple,
        belowMinimumProbability = bid.belowMinimumProbability,
    )

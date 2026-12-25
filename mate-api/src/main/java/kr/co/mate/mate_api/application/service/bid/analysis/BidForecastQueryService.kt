package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastStatus
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import kr.co.mate.mate_api.domain.bidanalysis.forecast.ForecastRates
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** 저장한 예측을 공고의 금액과 합쳐 화면에 그릴 값으로 만든다. */
@Service
class BidForecastQueryService(
    private val reader: BidForecastReader,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidForecastQueryUseCase {
    /** 예측과 기초금액을 따로 읽는 사이에 새로 수집한 값이 섞이지 않도록 한 시점의 자료만 본다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getForecast(
        accountId: Long,
        bidNoticeId: Long,
    ): BidForecastResult {
        if (bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        publicationGuard.requirePublished(bidNoticeId)
        return when (val reading = reader.findAll(accountId, listOf(bidNoticeId))[bidNoticeId]) {
            is BidForecastReading.Available -> BidForecastResult(BidForecastStatus.AVAILABLE, BidForecastDetail(reading).toResult())
            is BidForecastReading.Unavailable -> BidForecastResult(reading.status, detail = null)
            null -> throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=$bidNoticeId")
        }
    }
}

/** 예측 하나를 예정가격이 나올 수 있는 범위 안에서 펼친다. */
private class BidForecastDetail(
    private val reading: BidForecastReading.Available,
) {
    private val forecast = reading.stored.forecast
    private val distribution = PlannedPriceDistribution.of(reading.stored.reservePriceRange)

    fun toResult(): BidForecastResult.Detail {
        val zones = (0 until ForecastRates.ZONE_COUNT).filter { isPossible(it, ForecastRates.ZONE_WIDTH) }
        val chances = (0 until ForecastRates.CHANCE_COUNT).filter { isPossible(it, ForecastRates.CHANCE_WIDTH) }
        return BidForecastResult.Detail(
            recommended = bidAt(reading.recommendedRate, forecast.firstPlaceProbability),
            averageProbability = forecast.averageProbability.rounded(PROBABILITY_SCALE),
            expectedCompanyCount = forecast.companyCount,
            expectedCompanyCountLow = forecast.companyCountLow,
            expectedCompanyCountHigh = forecast.companyCountHigh,
            similarOpeningCount = forecast.similarOpeningCount,
            learnedFrom = forecast.learnedFrom.toKoreanDay(),
            // 배운 개찰은 모두 이 시각 전에 열렸으므로 1초 앞이 마지막 개찰의 날이다.
            learnedUntil = forecast.learnedUntil.minusSeconds(1).toKoreanDay(),
            generatedAt = reading.stored.generatedAt,
            zones = zones.map(::zoneOf),
            chances = chances.map(::chanceOf),
            topZones = zones.sortedByDescending(::chanceInZone).take(TOP_ZONE_COUNT).map(::topZoneOf),
        )
    }

    /** 예정가격이 이 칸에서 정해질 수 있는지 본다. */
    private fun isPossible(
        index: Int,
        width: Double,
    ): Boolean {
        val from = ForecastRates.FIRST_RATE + index * width
        val possible = distribution.possibleRates
        return from + width > possible.start + FLOATING_ERROR && from < possible.endInclusive - FLOATING_ERROR
    }

    private fun startOf(
        index: Int,
        width: Double,
    ): BigDecimal = (ForecastRates.FIRST_RATE + index * width).rounded(START_SCALE)

    private fun zoneOf(index: Int): BidForecastResult.Zone {
        val from = ForecastRates.FIRST_RATE + index * ForecastRates.ZONE_WIDTH
        val plannedPriceShare = distribution.probabilityAtMost(from + ForecastRates.ZONE_WIDTH) - distribution.probabilityAtMost(from)
        return BidForecastResult.Zone(
            fromRate = startOf(index, ForecastRates.ZONE_WIDTH),
            plannedPriceShare = plannedPriceShare.rounded(PROBABILITY_SCALE),
            companyShare = forecast.companyShares[index].rounded(PROBABILITY_SCALE),
        )
    }

    private fun chanceOf(index: Int) =
        BidForecastResult.Chance(
            fromRate = startOf(index, ForecastRates.CHANCE_WIDTH),
            firstPlaceProbability = forecast.firstPlaceChances[index].rounded(PROBABILITY_SCALE),
        )

    private fun topZoneOf(index: Int): BidForecastResult.TopZone {
        val best = chanceCellsIn(index).maxBy { forecast.firstPlaceChances[it] }
        return BidForecastResult.TopZone(
            zone = zoneOf(index),
            bid = bidAt(reading.personalRate(ForecastRates.centerOf(best)), chanceInZone(index)),
        )
    }

    private fun chanceInZone(index: Int): Double = chanceCellsIn(index).map { forecast.firstPlaceChances[it] }.average()

    /** 0.1%p 구간 하나에는 1순위 확률을 구한 0.05%p 칸이 두 개 든다. */
    private fun chanceCellsIn(zoneIndex: Int): List<Int> = listOf(2 * zoneIndex, 2 * zoneIndex + 1)

    private fun bidAt(
        rate: BigDecimal,
        firstPlaceProbability: Double,
    ): BidForecastResult.Bid {
        val bidAmount = reading.rule.bidAmountAt(rate)
        return BidForecastResult.Bid(
            rate = rate,
            bidAmount = bidAmount,
            firstPlaceProbability = firstPlaceProbability.rounded(PROBABILITY_SCALE),
            averageMultiple = (firstPlaceProbability / forecast.averageProbability).rounded(MULTIPLE_SCALE),
            belowMinimumProbability = reading.rule.belowMinimumProbability(bidAmount, distribution).rounded(PROBABILITY_SCALE),
        )
    }

    private fun Instant.toKoreanDay(): LocalDate = atOffset(ZoneOffset.UTC).toKoreanDate()

    private companion object {
        const val TOP_ZONE_COUNT = 10
        const val START_SCALE = 2
        const val PROBABILITY_SCALE = 6
        const val MULTIPLE_SCALE = 2
        const val FLOATING_ERROR = 1e-6
    }
}

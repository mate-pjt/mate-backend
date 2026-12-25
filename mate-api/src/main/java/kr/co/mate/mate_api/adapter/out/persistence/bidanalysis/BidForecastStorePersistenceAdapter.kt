package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeRateForecastsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.ZoneOffset

/** 공고마다 예측 하나를 한 줄로 저장하고 읽는다. */
@Repository
class BidForecastStorePersistenceAdapter(
    private val dsl: DSLContext,
) : BidForecastStorePort,
    BidForecastReadPort {
    override fun saveAll(commands: List<BidForecastSaveCommand>) {
        if (commands.isEmpty()) return
        dsl
            .batch(
                commands.map { command ->
                    dsl
                        .insertInto(BID_NOTICE_RATE_FORECASTS)
                        .set(command.toRecord())
                        .onConflict(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID)
                        .doUpdate()
                        .setAllToExcluded()
                        .where(DSL.excluded(BID_NOTICE_RATE_FORECASTS.IS_BACKTEST).isFalse)
                },
            ).execute()
    }

    private fun BidForecastSaveCommand.toRecord(): BidNoticeRateForecastsRecord {
        val row = dsl.newRecord(BID_NOTICE_RATE_FORECASTS)
        row.bidNoticeId = bidNoticeId
        row.isBacktest = isBacktest
        row.reservePriceRange = reservePriceRange.toShort()
        row.recommendedRate = forecast.recommendedRate.toBigDecimal().toStoredRate()
        row.firstPlaceProbability = forecast.firstPlaceProbability
        row.averageProbability = forecast.averageProbability
        row.expectedCompanyCount = forecast.companyCount
        row.expectedCompanyCountLow = forecast.companyCountLow
        row.expectedCompanyCountHigh = forecast.companyCountHigh
        row.similarOpeningCount = forecast.similarOpeningCount
        row.firstPlaceChances = forecast.firstPlaceChances.toStoredArray()
        row.companyShares = forecast.companyShares.toStoredArray()
        row.learnedFrom = forecast.learnedFrom.atOffset(ZoneOffset.UTC)
        row.learnedUntil = forecast.learnedUntil.atOffset(ZoneOffset.UTC)
        row.generatedAt = generatedAt
        return row
    }

    override fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidForecastReadModel> =
        dsl
            .selectFrom(BID_NOTICE_RATE_FORECASTS)
            .where(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_RATE_FORECASTS.IS_BACKTEST.isFalse)
            .fetch()
            .associate { requireNotNull(it.bidNoticeId) to it.toReadModel() }

    private fun BidNoticeRateForecastsRecord.toReadModel() =
        BidForecastReadModel(
            reservePriceRange = requireNotNull(reservePriceRange).toInt(),
            forecast =
                RateForecast(
                    recommendedRate = requireNotNull(recommendedRate).toRate().toDouble(),
                    firstPlaceProbability = requireNotNull(firstPlaceProbability),
                    averageProbability = requireNotNull(averageProbability),
                    companyCount = requireNotNull(expectedCompanyCount),
                    companyCountLow = requireNotNull(expectedCompanyCountLow),
                    companyCountHigh = requireNotNull(expectedCompanyCountHigh),
                    similarOpeningCount = requireNotNull(similarOpeningCount),
                    firstPlaceChances = requireNotNull(firstPlaceChances).toDoubles(),
                    companyShares = requireNotNull(companyShares).toDoubles(),
                    learnedFrom = requireNotNull(learnedFrom).toInstant(),
                    learnedUntil = requireNotNull(learnedUntil).toInstant(),
                ),
            generatedAt = requireNotNull(generatedAt),
        )

    private fun Array<Float?>.toDoubles() = DoubleArray(size) { requireNotNull(this[it]).toDouble() }

    private fun DoubleArray.toStoredArray(): Array<Float?> = Array(size) { this[it].toFloat() }
}

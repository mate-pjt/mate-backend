package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeRateForecastsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 공고마다 예측 하나를 한 줄로 저장한다. */
@Repository
class BidForecastStorePersistenceAdapter(
    private val dsl: DSLContext,
) : BidForecastStorePort {
    override fun saveAll(commands: List<BidForecastSaveCommand>) {
        if (commands.isEmpty()) return
        dsl
            .batch(
                commands.map { command ->
                    dsl
                        .insertInto(BID_NOTICE_RATE_FORECASTS)
                        .set(command.toRecord())
                        .onConflict(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID)
                        .doNothing()
                },
            ).execute()
    }

    private fun BidForecastSaveCommand.toRecord(): BidNoticeRateForecastsRecord {
        val row = dsl.newRecord(BID_NOTICE_RATE_FORECASTS)
        row.bidNoticeId = bidNoticeId
        row.isBacktest = true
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
        row.learnedFrom = forecast.learnedFrom.toUtc()
        row.learnedUntil = forecast.learnedUntil.toUtc()
        row.generatedAt = generatedAt
        return row
    }

    private fun DoubleArray.toStoredArray(): Array<Float?> = Array(size) { this[it].toFloat() }

    private fun Instant.toUtc(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}

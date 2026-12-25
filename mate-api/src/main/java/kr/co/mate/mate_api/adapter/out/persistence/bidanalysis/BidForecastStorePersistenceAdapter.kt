package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeRateForecastsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import org.jooq.DSLContext
import org.jooq.Query
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 공고마다 예측 하나를 한 줄로 저장하고 읽는다. */
@Repository
internal class BidForecastStorePersistenceAdapter(
    private val dsl: DSLContext,
    private val notices: BiddableNoticeConditionFactory,
) : BidForecastStorePort,
    BidForecastReadPort {
    override fun saveAll(commands: List<BidForecastSaveCommand>): Int =
        if (commands.isEmpty()) 0 else dsl.batch(commands.map { it.toQuery() }).execute().sum()

    /** 투찰이 끝났거나 취소된 공고에는 새로 넣지도, 있던 예측을 고치지도 않는다. 저장하는 동안에도 마감되므로 한 건씩 저장하는 순간의 시각으로 가린다. */
    private fun BidForecastSaveCommand.toQuery(): Query {
        val row = toRecord()
        val savedAt = DSL.function("clock_timestamp", OffsetDateTime::class.java)
        val isForecastable = if (isBacktest) DSL.noCondition() else notices.closesAt().gt(savedAt)
        return dsl
            .insertInto(BID_NOTICE_RATE_FORECASTS, *row.fields())
            .select(DSL.select(*row.valuesRow().fields()).from(BID_NOTICES).where(BID_NOTICES.ID.eq(bidNoticeId).and(isForecastable)))
            .onConflict(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID)
            .doUpdate()
            .setAllToExcluded()
            .where(DSL.excluded(BID_NOTICE_RATE_FORECASTS.IS_BACKTEST).isFalse)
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
            .select(BID_NOTICE_RATE_FORECASTS.asterisk())
            .from(BID_NOTICE_RATE_FORECASTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID))
            .where(BID_NOTICES.ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_RATE_FORECASTS.IS_BACKTEST.isFalse)
            .and(notices.isValid())
            .fetchInto(BID_NOTICE_RATE_FORECASTS)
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

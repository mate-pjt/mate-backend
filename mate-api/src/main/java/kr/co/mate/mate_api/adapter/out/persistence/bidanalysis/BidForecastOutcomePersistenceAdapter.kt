package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.adapter.out.persistence.bid.bidNoticeClosingAt
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_FORECAST_OUTCOMES
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** AI 투찰가를 넣어 본 결과를 개찰 회차마다 한 줄로 저장하고 읽는다. */
@Repository
class BidForecastOutcomePersistenceAdapter(
    private val dsl: DSLContext,
) : BidForecastOutcomeStorePort,
    BidNoticeStandingReadPort {
    override fun findDue(limit: Int): List<DueForecastOutcomeReadModel> =
        dsl
            .select(
                BID_OPENING_ANALYSES.BID_NOTICE_ID,
                BID_OPENING_ANALYSES.BID_RESULT_ID,
                BID_OPENING_ANALYSES.ANALYZED_AT,
                BID_NOTICE_RATE_FORECASTS.RECOMMENDED_RATE,
            ).from(BID_OPENING_ANALYSES)
            .join(BID_NOTICE_RATE_FORECASTS)
            .on(isForecastBeforeOpening())
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .leftJoin(BID_OPENING_FORECAST_OUTCOMES)
            .on(isCurrentForecastOutcome())
            .where(isCalculated())
            // 마감 뒤에 열린 다른 개찰까지 배운 예측은 투찰할 때 볼 수 없던 금액이다.
            .and(BID_NOTICE_RATE_FORECASTS.LEARNED_UNTIL.le(biddingClosedAt()))
            .and(BID_NOTICE_RATE_FORECASTS.RESERVE_PRICE_RANGE.eq(BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE))
            .and(BID_NOTICE_RATE_FORECASTS.SIMILAR_OPENING_COUNT.ge(RateForecast.MINIMUM_SIMILAR_OPENINGS))
            .and(BID_OPENING_FORECAST_OUTCOMES.BID_RESULT_ID.isNull)
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT.desc(), BID_OPENING_ANALYSES.BID_RESULT_ID.desc())
            .limit(limit)
            .fetch { row ->
                DueForecastOutcomeReadModel(
                    bidNoticeId = requireNotNull(row[BID_OPENING_ANALYSES.BID_NOTICE_ID]),
                    bidResultId = requireNotNull(row[BID_OPENING_ANALYSES.BID_RESULT_ID]),
                    recommendedRate = requireNotNull(row[BID_NOTICE_RATE_FORECASTS.RECOMMENDED_RATE]).toRate(),
                    analyzedAt = requireNotNull(row[BID_OPENING_ANALYSES.ANALYZED_AT]),
                )
            }

    override fun save(command: BidForecastOutcomeSaveCommand) {
        val row = dsl.newRecord(BID_OPENING_FORECAST_OUTCOMES)
        row.bidResultId = command.bidResultId
        row.bidRate = command.outcome.bidRate.toStoredRate()
        row.bidAmount = command.outcome.bidAmount
        row.position = command.outcome.position.name
        // 다시 넣어 봤을 때 전의 순위가 남지 않도록 NULL도 직접 넣는다.
        row.openingRank = command.outcome.expectedRank
        row.belowMinimumOrder = command.outcome.belowMinimumOrder
        row.combinationCount = command.outcome.combinationCount
        row.sameAmountCount = command.outcome.sameAmountCompanyCount
        row.evaluatedAt = command.analyzedAt
        dsl
            .insertInto(BID_OPENING_FORECAST_OUTCOMES)
            .set(row)
            .onConflict(BID_OPENING_FORECAST_OUTCOMES.BID_RESULT_ID)
            .doUpdate()
            .setAllToExcluded()
            .execute()
    }

    override fun findLatest(
        bidNoticeIds: Collection<Long>,
        bidderId: Int?,
    ): Map<Long, BidNoticeStandingReadModel> {
        val bidder = bidderId?.let { StoredBidderColumns(it) }
        return selectOutcomes(bidder)
            .distinctOn(BID_OPENING_ANALYSES.BID_NOTICE_ID)
            .from(BID_OPENING_ANALYSES)
            .leftJoin(BID_OPENING_FORECAST_OUTCOMES)
            .on(isCurrentForecastOutcome())
            .where(BID_OPENING_ANALYSES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(isCalculated())
            .orderBy(
                listOfNotNull(
                    BID_OPENING_ANALYSES.BID_NOTICE_ID,
                    bidder?.isAbsent,
                    BID_OPENING_ANALYSES.OPENED_AT.desc(),
                    BID_OPENING_ANALYSES.BID_RESULT_ID.desc(),
                ),
            ).fetch()
            .associate {
                val standing = BidNoticeStandingReadModel(it.toForecastOutcome(), bidder?.read(it))
                requireNotNull(it[BID_OPENING_ANALYSES.BID_NOTICE_ID]) to standing
            }
    }

    override fun findForecastOutcome(
        bidNoticeId: Long,
        bidResultId: Long,
    ): ForecastOutcomeReadModel? =
        selectOutcomes(bidder = null)
            .from(BID_OPENING_ANALYSES)
            .join(BID_OPENING_FORECAST_OUTCOMES)
            .on(isCurrentForecastOutcome())
            .where(BID_OPENING_ANALYSES.BID_RESULT_ID.eq(bidResultId))
            .and(BID_OPENING_ANALYSES.BID_NOTICE_ID.eq(bidNoticeId))
            .and(isCalculated())
            .fetchOne { it.toForecastOutcome() }

    /** 그 회차의 투찰을 마감한 때다. 다시 입찰한 회차는 앞 회차에서 알린 재입찰 마감이고, 마감을 모르면 개찰한 때로 본다. */
    private fun biddingClosedAt(): Field<OffsetDateTime?> {
        val current = BID_NOTICE_RESULTS.`as`("current_result")
        val previous = BID_NOTICE_RESULTS.`as`("previous_result")
        val rebidClosedAt =
            dsl
                .select(DSL.max(previous.REBID_DEADLINE_AT))
                .from(current)
                .join(previous)
                .on(previous.BID_NOTICE_ID.eq(current.BID_NOTICE_ID))
                .and(previous.BID_CLSFC_NO.eq(current.BID_CLSFC_NO))
                .and(previous.RBID_NO.lt(current.RBID_NO))
                .and(previous.DELETED_AT.isNull)
                .where(current.ID.eq(BID_OPENING_ANALYSES.BID_RESULT_ID))
        return DSL.coalesce(DSL.field(rebidClosedAt), bidNoticeClosingAt(), BID_OPENING_ANALYSES.OPENED_AT)
    }

    private fun selectOutcomes(bidder: StoredBidderColumns?) =
        dsl
            .select(BID_OPENING_ANALYSES.BID_NOTICE_ID, BID_OPENING_ANALYSES.COMPANY_COUNT)
            .select(BID_OPENING_FORECAST_OUTCOMES.fields().toList())
            .select(bidder?.fields.orEmpty())
}

package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.adapter.out.persistence.bid.bidNoticeClosingAt
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_FORECAST_SCORING_QUEUE
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_FORECAST_OUTCOMES
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.SelectField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** AI 투찰가를 넣어 본 결과를 개찰 회차마다 한 줄로 저장하고 읽는다. */
@Repository
class BidForecastOutcomePersistenceAdapter(
    private val dsl: DSLContext,
) : BidForecastOutcomeStorePort,
    BidNoticeStandingReadPort {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun findDue(limit: Int): List<DueForecastOutcomeReadModel> {
        dequeueSettled()
        return selectDue(
            BID_OPENING_ANALYSES.BID_NOTICE_ID,
            BID_OPENING_ANALYSES.BID_RESULT_ID,
            BID_OPENING_ANALYSES.ANALYZED_AT,
            BID_NOTICE_RATE_FORECASTS.RECOMMENDED_RATE,
        ).orderBy(BID_OPENING_ANALYSES.OPENED_AT.desc(), BID_OPENING_ANALYSES.BID_RESULT_ID.desc())
            .limit(limit)
            .fetch { row ->
                DueForecastOutcomeReadModel(
                    bidNoticeId = requireNotNull(row[BID_OPENING_ANALYSES.BID_NOTICE_ID]),
                    bidResultId = requireNotNull(row[BID_OPENING_ANALYSES.BID_RESULT_ID]),
                    recommendedRate = requireNotNull(row[BID_NOTICE_RATE_FORECASTS.RECOMMENDED_RATE]).toRate(),
                    analyzedAt = requireNotNull(row[BID_OPENING_ANALYSES.ANALYZED_AT]),
                )
            }
    }

    /**
     * 넣은 지 한 시간이 지났고, 이미 채점했거나 채점할 수 없는 개찰을 차례에서 뺀다. 개찰 계산이나 예측이 다시 저장되면 트리거가 다시 넣는다.
     *
     * 개찰과 예측을 동시에 저장하면 서로의 자료가 아직 보이지 않는다. 바로 빼면 늦게 끝난 예측을 놓치므로 한 시간 동안 남긴다.
     * 줄을 먼저 잠그고 그 뒤에 새로 읽어 판단한다. 한 번에 하면 판단하는 사이에 저장된 예측을 보지 못하고 지운다.
     */
    private fun dequeueSettled() {
        val queued =
            dsl
                .select(BID_FORECAST_SCORING_QUEUE.BID_RESULT_ID)
                .from(BID_FORECAST_SCORING_QUEUE)
                .where(DSL.condition("{0} < CURRENT_TIMESTAMP - INTERVAL '1 hour'", BID_FORECAST_SCORING_QUEUE.QUEUED_AT))
                .forUpdate()
                .skipLocked()
                .fetch(BID_FORECAST_SCORING_QUEUE.BID_RESULT_ID)
        if (queued.isEmpty()) return
        val due = selectDue(BID_OPENING_ANALYSES.BID_RESULT_ID).fetch(BID_OPENING_ANALYSES.BID_RESULT_ID).toSet()
        val settled = queued.filterNot { it in due }
        if (settled.isEmpty()) return
        dsl
            .deleteFrom(BID_FORECAST_SCORING_QUEUE)
            .where(BID_FORECAST_SCORING_QUEUE.BID_RESULT_ID.eq(DSL.any(*settled.toTypedArray())))
            .execute()
    }

    /** 차례에 든 개찰 중 지금 채점할 수 있고 아직 채점하지 않은 것이다. */
    private fun selectDue(vararg fields: SelectField<*>) =
        dsl
            .select(*fields)
            .from(BID_FORECAST_SCORING_QUEUE)
            .join(BID_OPENING_ANALYSES)
            .on(BID_OPENING_ANALYSES.BID_RESULT_ID.eq(BID_FORECAST_SCORING_QUEUE.BID_RESULT_ID))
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

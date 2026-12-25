package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastScoreReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastScoreReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ScoredOpeningReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.FirstPlaceExpectation
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_FORECAST_OUTCOMES
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

/** 예측, 실제 개찰, 넣어 본 결과를 한 줄로 이어 SQL로 더한다. */
@Repository
class BidForecastScorePersistenceAdapter(
    private val dsl: DSLContext,
) : BidForecastScoreReadPort {
    /** 실제 1순위는 배열에서 하한선 미달 바로 다음 자리다. 그 자리가 예정가격을 넘은 업체면 1순위가 없던 개찰이다. */
    override fun summarize(
        openedFrom: OffsetDateTime,
        probabilityEdges: List<BigDecimal>,
    ): List<ForecastScoreReadModel> =
        dsl
            .fetch(
                """
                SELECT analysis.bid_type, date_trunc('month', analysis.opened_at AT TIME ZONE 'Asia/Seoul')::date AS month_start,
                       date_trunc('week', analysis.opened_at AT TIME ZONE 'Asia/Seoul')::date AS week_start,
                       width_bucket(forecast.first_place_probability, {1}::float8[]) AS probability_band,
                       min(analysis.opened_at) AS first_opened_at, max(analysis.opened_at) AS last_opened_at,
                       count(*) AS opening_count, count(*) FILTER (WHERE forecast.is_backtest) AS backtest_count,
                       sum(outcome.combination_count / {2}::float8 / outcome.same_amount_count) AS expected_count,
                       sum(1.0::float8 / (analysis.company_count + 1)) AS average_count,
                       coalesce(sum(winner.combination_count / {2}::float8 / winner.same_amount_count), 0) AS actual_expected_count,
                       coalesce(sum(1.0::float8 / winner.company_count), 0) AS actual_average_count,
                       count(winner.company_count) AS actual_first_place_count,
                       count(*) FILTER (WHERE outcome.combination_count * winner.same_amount_count
                           > winner.combination_count * outcome.same_amount_count) AS better_than_actual_count,
                       sum(forecast.first_place_probability) AS predicted_count,
                       count(*) FILTER (WHERE outcome.opening_rank = 1 AND outcome.same_amount_count = 1) AS first_place_count,
                       count(*) FILTER (WHERE outcome.opening_rank <= 10) AS top_ten_count,
                       count(*) FILTER (WHERE outcome.position = 'BELOW_MINIMUM') AS below_minimum_count,
                       count(*) FILTER (WHERE analysis.company_count BETWEEN forecast.expected_company_count_low
                           AND forecast.expected_company_count_high) AS company_count_in_range
                FROM $SCORED_OPENINGS
                LEFT JOIN LATERAL (
                    SELECT analysis.company_count, analysis.combination_counts[analysis.below_minimum_count + 1] AS combination_count,
                           analysis.same_amount_counts[analysis.below_minimum_count + 1] AS same_amount_count
                    WHERE analysis.below_minimum_count + analysis.above_planned_price_count < analysis.company_count
                ) winner ON true
                WHERE $IS_SCORED
                GROUP BY analysis.bid_type, month_start, week_start, probability_band
                """.trimIndent(),
                DSL.value(openedFrom),
                DSL.value(probabilityEdges.toTypedArray()),
                DSL.value(ReservePriceDraw.COMBINATION_COUNT),
            ).map { it.toScore() }

    private fun Record.toScore() =
        ForecastScoreReadModel(
            bidType = BidType.valueOf(get("bid_type", String::class.java)),
            month = YearMonth.from(get("month_start", LocalDate::class.java)),
            weekStart = get("week_start", LocalDate::class.java),
            probabilityBand = get("probability_band", Int::class.java),
            period =
                BidOpeningPeriodReadModel(
                    firstOpenedAt = get("first_opened_at", OffsetDateTime::class.java),
                    lastOpenedAt = get("last_opened_at", OffsetDateTime::class.java),
                ),
            openingCount = get("opening_count", Int::class.java),
            backtestCount = get("backtest_count", Int::class.java),
            expectation = FirstPlaceExpectation(get("expected_count", Double::class.java), get("average_count", Double::class.java)),
            actualExpectation =
                FirstPlaceExpectation(get("actual_expected_count", Double::class.java), get("actual_average_count", Double::class.java)),
            actualFirstPlaceCount = get("actual_first_place_count", Int::class.java),
            betterThanActualCount = get("better_than_actual_count", Int::class.java),
            predictedCount = get("predicted_count", Double::class.java),
            firstPlaceCount = get("first_place_count", Int::class.java),
            topTenCount = get("top_ten_count", Int::class.java),
            belowMinimumCount = get("below_minimum_count", Int::class.java),
            companyCountInRange = get("company_count_in_range", Int::class.java),
        )

    override fun findCompanyCountErrorRatio(openedFrom: OffsetDateTime): Double? =
        dsl
            .fetchSingle(
                """
                SELECT exp(percentile_cont(0.5) WITHIN GROUP (
                    ORDER BY abs(ln(analysis.company_count::float8 / forecast.expected_company_count))
                )) AS error_ratio
                FROM $SCORED_OPENINGS
                WHERE $IS_SCORED
                """.trimIndent(),
                DSL.value(openedFrom),
            ).get("error_ratio", Double::class.javaObjectType)

    override fun findRecent(
        openedFrom: OffsetDateTime,
        limit: Int,
    ): List<ScoredOpeningReadModel> =
        dsl
            .select(
                BID_OPENING_ANALYSES.BID_NOTICE_ID,
                BID_NOTICES.NOTICE_NAME,
                BID_OPENING_ANALYSES.OPENED_AT,
                BID_OPENING_ANALYSES.PLANNED_PRICE_RATE,
                BID_OPENING_ANALYSES.COMPANY_COUNT,
            ).select(BID_OPENING_FORECAST_OUTCOMES.fields().toList())
            .from(BID_OPENING_ANALYSES)
            .join(BID_OPENING_FORECAST_OUTCOMES)
            .on(isCurrentForecastOutcome())
            .join(BID_NOTICE_RATE_FORECASTS)
            .on(isForecastBeforeOpening())
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .where(BID_OPENING_ANALYSES.OPENED_AT.ge(openedFrom))
            .and(isCalculated())
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT.desc(), BID_OPENING_ANALYSES.BID_RESULT_ID.desc())
            .limit(limit)
            .fetch { row ->
                ScoredOpeningReadModel(
                    bidNoticeId = requireNotNull(row[BID_OPENING_ANALYSES.BID_NOTICE_ID]),
                    noticeName = requireNotNull(row[BID_NOTICES.NOTICE_NAME]),
                    openedAt = requireNotNull(row[BID_OPENING_ANALYSES.OPENED_AT]),
                    plannedPriceRate = requireNotNull(row[BID_OPENING_ANALYSES.PLANNED_PRICE_RATE]).toRate(),
                    outcome = requireNotNull(row.toForecastOutcome()),
                )
            }

    private companion object {
        /** [isCurrentForecastOutcome]와 [isForecastBeforeOpening]을 SQL로 쓴 것이다. [findRecent]와 같은 개찰을 센다. */
        const val SCORED_OPENINGS =
            """bid_opening_forecast_outcomes outcome
                JOIN bid_opening_analyses analysis
                    ON analysis.bid_result_id = outcome.bid_result_id AND outcome.evaluated_at = analysis.analyzed_at
                JOIN bid_notice_rate_forecasts forecast
                    ON forecast.bid_notice_id = analysis.bid_notice_id AND forecast.learned_until <= analysis.opened_at"""

        /** 넣어 본 뒤에 원본이 바뀌어 이제 계산할 수 없는 개찰은 뺀다. */
        const val IS_SCORED = "analysis.opened_at >= {0} AND analysis.status = 'AVAILABLE'"
    }
}

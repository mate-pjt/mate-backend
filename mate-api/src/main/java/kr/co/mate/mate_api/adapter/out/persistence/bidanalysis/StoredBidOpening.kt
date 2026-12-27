package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_FORECAST_OUTCOMES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL
import java.math.BigDecimal

private const val STORED_RATE_SCALE = 4

/** 소수 넷째 자리까지인 비율(%)을 정수로 바꾼다. 잘못 입력해 터무니없이 큰 금액은 정수의 끝값으로 모은다. */
internal fun BigDecimal.toStoredRate(): Int =
    movePointRight(STORED_RATE_SCALE)
        .toBigInteger()
        .coerceIn(Int.MIN_VALUE.toBigInteger(), Int.MAX_VALUE.toBigInteger())
        .toInt()

/** 저장한 정수를 비율(%)로 되돌린다. */
internal fun Int.toRate(): BigDecimal = BigDecimal.valueOf(toLong(), STORED_RATE_SCALE)

/** 고른 기간과 업무의 개찰이다. */
internal fun BidOpeningFilter.toCondition(): Condition {
    val opened = BID_OPENING_ANALYSES.OPENED_AT.ge(openedFrom)
    return bidType?.let { opened.and(BID_OPENING_ANALYSES.BID_TYPE.eq(it.name)) } ?: opened
}

/** 계산할 수 있던 개찰이다. */
internal fun isCalculated(): Condition = BID_OPENING_ANALYSES.STATUS.eq(BidOpeningAnalysisStatus.AVAILABLE.name)

/**
 * 개찰 계산과 함께 읽을 AI 투찰가의 결과다. 개찰을 다시 계산했으면, 다시 넣어 볼 때까지 전의 결과를 읽지 않는다.
 *
 * 두 작업은 따로 돌아, 넣어 보는 사이에도 개찰이 다시 계산될 수 있다. 그래서 넣어 본 시각이 아니라, 넣어 볼 때 읽은 계산의 시각을
 * 저장해 두고 지금 계산과 같은지 본다.
 */
internal fun isCurrentForecastOutcome(): Condition =
    BID_OPENING_FORECAST_OUTCOMES.BID_RESULT_ID
        .eq(BID_OPENING_ANALYSES.BID_RESULT_ID)
        .and(BID_OPENING_FORECAST_OUTCOMES.EVALUATED_AT.eq(BID_OPENING_ANALYSES.ANALYZED_AT))

/** 개찰에 넣어 볼 예측이다. 재입찰의 예측은 첫 개찰 뒤의 자료까지 배웠을 수 있어, 그때는 첫 개찰과 잇지 않는다. */
internal fun isForecastBeforeOpening(): Condition =
    BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID
        .eq(BID_OPENING_ANALYSES.BID_NOTICE_ID)
        .and(BID_NOTICE_RATE_FORECASTS.LEARNED_UNTIL.le(BID_OPENING_ANALYSES.OPENED_AT))

/**
 * 고른 개찰에 참여한 모든 업체의 투찰을 사정률 구간마다 센다.
 *
 * @param openings 셀 개찰의 조건
 * @param edges 구간을 나누는 비율(%). 낮은 값부터다.
 * @return 낮은 구간부터 센 투찰 수. 크기는 edges보다 하나 크다.
 */
internal fun DSLContext.countBidsByRateBand(
    openings: Condition,
    edges: List<BigDecimal>,
): List<Int> {
    val counts =
        fetch(
            """
            SELECT width_bucket(item.bid_rate, {0}) AS band, count(*) AS bid_count
            FROM bid_opening_analyses
            CROSS JOIN LATERAL unnest(bid_opening_analyses.bid_rates) AS item(bid_rate)
            WHERE {1}
            GROUP BY band
            """.trimIndent(),
            DSL.value(edges.map { it.toStoredRate() }.toTypedArray()),
            openings,
        ).associate { it.get("band", Int::class.java) to it.get("bid_count", Int::class.java) }
    return List(edges.size + 1) { counts[it] ?: 0 }
}

/**
 * openings의 업체 배열을 item으로 펼친 뒤, 묶은 투찰을 더하는 열이다.
 *
 * bid_count, first_place_count, expected_count, average_count 순서다.
 */
internal const val BIDDER_TOTAL_COLUMNS =
    """count(*) AS bid_count, count(*) FILTER (WHERE item.opening_rank = 1) AS first_place_count,
              sum(item.combination_count / ${ReservePriceDraw.COMBINATION_COUNT}::float8 / item.same_amount_count) AS expected_count,
              sum(1.0::float8 / openings.company_count) AS average_count"""

/** openings의 업체 배열을 item으로 펼치는 SQL이다. */
internal const val UNNESTED_BIDS =
    """unnest(openings.bidder_ids, openings.opening_ranks, openings.combination_counts, openings.same_amount_counts)
           AS item(bidder_id, opening_rank, combination_count, same_amount_count)"""

/**
 * openings라는 이름으로 고른 개찰의 업체 배열을 펼쳐 업체마다 더하는 SQL이다. 사업자번호를 모르는 업체는 뺀다.
 *
 * 열은 bidder_id와 [BIDDER_TOTAL_COLUMNS]다.
 */
internal const val BIDDER_TOTALS_OF_OPENINGS =
    """SELECT item.bidder_id, $BIDDER_TOTAL_COLUMNS
       FROM openings CROSS JOIN LATERAL $UNNESTED_BIDS
       WHERE item.bidder_id IS NOT NULL
       GROUP BY item.bidder_id"""

/**
 * 개찰 배열에서 한 업체의 자리를 찾아 그 자리의 값만 읽는 열이다.
 *
 * 배열은 하한선 미달, 1순위를 겨룬 업체, 예정가격을 넘은 업체 순서다. 그래서 자리만으로 결과를 되살릴 수 있다.
 */
internal class StoredBidderColumns(
    bidderId: Int,
) {
    private val place = DSL.field("array_position({0}, {1})", Int::class.java, BID_OPENING_ANALYSES.BIDDER_IDS, DSL.value(bidderId))
    private val openingRank = DSL.arrayGet(BID_OPENING_ANALYSES.OPENING_RANKS, place).`as`("bidder_opening_rank")
    private val bidRate = DSL.arrayGet(BID_OPENING_ANALYSES.BID_RATES, place).`as`("bidder_bid_rate")
    private val combinationCount = DSL.arrayGet(BID_OPENING_ANALYSES.COMBINATION_COUNTS, place).`as`("bidder_combination_count")
    private val sameAmountCount = DSL.arrayGet(BID_OPENING_ANALYSES.SAME_AMOUNT_COUNTS, place).`as`("bidder_same_amount_count")

    /** 업체가 참여하지 않은 개찰인지. 참여한 개찰을 앞에 놓고 고를 때 쓴다. */
    val isAbsent: Field<Boolean?> = DSL.field(place.isNull)

    /** 함께 읽어야 하는 열 */
    val fields: List<Field<*>> =
        listOf(
            BID_OPENING_ANALYSES.COMPANY_COUNT,
            BID_OPENING_ANALYSES.BELOW_MINIMUM_COUNT,
            BID_OPENING_ANALYSES.ABOVE_PLANNED_PRICE_COUNT,
            place,
            openingRank,
            bidRate,
            combinationCount,
            sameAmountCount,
        )

    /** @return 업체가 참여하지 않았거나 계산할 수 없는 개찰이면 null */
    fun read(row: Record): BidStandingReadModel? {
        val place = row[place] ?: return null
        val rate = row[bidRate] ?: return null
        val belowMinimumCount = requireNotNull(row[BID_OPENING_ANALYSES.BELOW_MINIMUM_COUNT])
        val abovePlannedPriceCount = requireNotNull(row[BID_OPENING_ANALYSES.ABOVE_PLANNED_PRICE_COUNT])
        return BidStandingReadModel(
            rate = rate.toRate(),
            position =
                when {
                    place <= belowMinimumCount -> BidAmountPosition.BELOW_MINIMUM
                    place > requireNotNull(row[BID_OPENING_ANALYSES.COMPANY_COUNT]) - abovePlannedPriceCount ->
                        BidAmountPosition.ABOVE_PLANNED_PRICE
                    else -> BidAmountPosition.ELIGIBLE
                },
            openingRank = row[openingRank],
            belowMinimumOrder = (belowMinimumCount - place + 1).takeIf { it > 0 },
            combinationCount = requireNotNull(row[combinationCount]),
            sameAmountCompanyCount = requireNotNull(row[sameAmountCount]),
        )
    }
}

/** @return 이 개찰에서 AI 투찰가가 놓였을 자리. 넣어 보지 않았으면 null */
internal fun Record.toForecastStanding(): BidStandingReadModel? =
    this[BID_OPENING_FORECAST_OUTCOMES.BID_RATE]?.let { rate ->
        BidStandingReadModel(
            rate = rate.toRate(),
            position = BidAmountPosition.valueOf(requireNotNull(this[BID_OPENING_FORECAST_OUTCOMES.POSITION])),
            openingRank = this[BID_OPENING_FORECAST_OUTCOMES.OPENING_RANK],
            belowMinimumOrder = this[BID_OPENING_FORECAST_OUTCOMES.BELOW_MINIMUM_ORDER],
            combinationCount = requireNotNull(this[BID_OPENING_FORECAST_OUTCOMES.COMBINATION_COUNT]),
            sameAmountCompanyCount = requireNotNull(this[BID_OPENING_FORECAST_OUTCOMES.SAME_AMOUNT_COUNT]),
        )
    }

/** @return 이 개찰에 AI 투찰가를 넣어 본 결과. 넣어 보지 않았으면 null */
internal fun Record.toForecastOutcome(): ForecastOutcomeReadModel? =
    toForecastStanding()?.let {
        ForecastOutcomeReadModel(
            bidAmount = requireNotNull(this[BID_OPENING_FORECAST_OUTCOMES.BID_AMOUNT]),
            standing = it,
            companyCount = requireNotNull(this[BID_OPENING_ANALYSES.COMPANY_COUNT]),
        )
    }

package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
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
 * openings라는 이름으로 고른 개찰의 업체 배열을 펼쳐 업체마다 더하는 SQL이다. 사업자번호를 모르는 업체는 뺀다.
 *
 * 열은 bidder_id, bid_count, first_place_count, expected_count, average_count 순서다. 뒤에 HAVING을 붙일 수 있다.
 */
internal const val BIDDER_TOTALS_OF_OPENINGS =
    """SELECT item.bidder_id, count(*) AS bid_count, count(*) FILTER (WHERE item.opening_rank = 1) AS first_place_count,
              sum(item.combination_count / ${ReservePriceDraw.COMBINATION_COUNT}::float8 / item.same_amount_count) AS expected_count,
              sum(1.0::float8 / openings.company_count) AS average_count
       FROM openings CROSS JOIN LATERAL unnest(bidder_ids, opening_ranks, combination_counts, same_amount_counts)
           AS item(bidder_id, opening_rank, combination_count, same_amount_count)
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

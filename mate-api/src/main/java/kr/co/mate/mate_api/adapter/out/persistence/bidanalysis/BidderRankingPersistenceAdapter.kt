package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRankingTable
import kr.co.mate.mate_api.application.port.out.bid.analysis.RankedBidderReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_BIDDERS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_BIDDER_RANKINGS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 계산해 둔 개찰의 업체 배열을 한 SQL로 펼쳐 더하고, 모든 순위표를 통째로 바꾼다. */
@Repository
class BidderRankingPersistenceAdapter(
    private val dsl: DSLContext,
) : BidderRankingPort {
    /**
     * 순위표마다 개찰을 다시 읽지 않는다. 개찰마다 속하는 가장 짧은 기간(months)으로 한 번만 더해 두고, 긴 기간은 짧은 기간의 합으로 만든다.
     *
     * 업체 대부분은 투찰이 적어 어느 순위표에도 들지 못한다. 그런 업체까지 더하면 메모리를 넘겨 임시 파일을 크게 쓰므로, 가장 긴 기간의
     * 모든 업무에서 투찰이 충분한 업체(frequent)를 먼저 고른다. OFFSET 0은 months를 투찰마다가 아니라 개찰마다 한 번 계산하게 한다.
     */
    override fun replaceAll(
        openedFromByMonths: Map<Int, OffsetDateTime>,
        minimumBidCount: Int,
        limit: Int,
    ) {
        val periods = openedFromByMonths.map { (months, openedFrom) -> DSL.row(months.toShort(), openedFrom) }
        val target = BidOpeningFilter(openedFromByMonths.values.min(), bidType = null).toCondition().and(isCalculated())
        dsl.transaction { configuration ->
            val tx = DSL.using(configuration)
            tx.deleteFrom(BID_OPENING_BIDDER_RANKINGS).execute()
            tx.execute(
                """
                INSERT INTO bid_opening_bidder_rankings
                    (months, bid_type, rank, bidder_id, bid_count, first_place_count, expected_first_place_count,
                     average_first_place_count, first_opened_at, last_opened_at)
                WITH periods(months, opened_from) AS (
                    VALUES {0}
                ), frequent AS MATERIALIZED (
                    SELECT item.bidder_id
                    FROM bid_opening_analyses CROSS JOIN LATERAL unnest(bid_opening_analyses.bidder_ids) AS item(bidder_id)
                    WHERE {1} AND item.bidder_id IS NOT NULL
                    GROUP BY item.bidder_id
                    HAVING count(*) >= {2}
                ), totals AS MATERIALIZED (
                    SELECT item.bidder_id, openings.bid_type, openings.months, $BIDDER_TOTAL_COLUMNS
                    FROM (
                        SELECT bid_type, company_count, bidder_ids, opening_ranks, combination_counts, same_amount_counts,
                               (SELECT min(periods.months) FROM periods WHERE periods.opened_from <= opened_at) AS months
                        FROM bid_opening_analyses
                        WHERE {1}
                        OFFSET 0
                    ) AS openings
                    CROSS JOIN LATERAL $UNNESTED_BIDS
                    JOIN frequent ON frequent.bidder_id = item.bidder_id
                    GROUP BY item.bidder_id, openings.bid_type, openings.months
                ), bidders AS (
                    SELECT periods.months, coalesce(totals.bid_type, {3}) AS bid_type, totals.bidder_id,
                           sum(bid_count) AS bid_count, sum(first_place_count) AS first_place_count,
                           sum(expected_count) AS expected_count, sum(average_count) AS average_count
                    FROM totals JOIN periods ON periods.months >= totals.months
                    GROUP BY GROUPING SETS ((periods.months, totals.bidder_id, totals.bid_type), (periods.months, totals.bidder_id))
                    HAVING sum(bid_count) >= {2}
                ), ranked AS (
                    SELECT bidders.*, row_number() OVER (
                        PARTITION BY months, bid_type ORDER BY expected_count / average_count DESC, bidder_id
                    ) AS rank
                    FROM bidders
                ), spans AS (
                    SELECT periods.months, coalesce(bid_opening_analyses.bid_type, {3}) AS bid_type,
                           min(opened_at) AS first_opened_at, max(opened_at) AS last_opened_at
                    FROM bid_opening_analyses JOIN periods ON periods.opened_from <= opened_at
                    WHERE {1}
                    GROUP BY GROUPING SETS ((periods.months, bid_opening_analyses.bid_type), (periods.months))
                )
                SELECT months, bid_type, rank, bidder_id, bid_count, first_place_count, expected_count, average_count,
                       first_opened_at, last_opened_at
                FROM ranked JOIN spans USING (months, bid_type)
                WHERE rank <= {4}
                """.trimIndent(),
                DSL.list(periods),
                target,
                DSL.value(minimumBidCount),
                DSL.inline(ALL_BID_TYPES),
                DSL.value(limit),
            )
        }
    }

    override fun find(table: BidderRankingTable): List<RankedBidderReadModel> =
        dsl
            .select(BID_OPENING_BIDDER_RANKINGS.fields().toList() + STORED_BIDDER_FIELDS)
            .from(BID_OPENING_BIDDER_RANKINGS)
            .join(BID_OPENING_BIDDERS)
            .on(BID_OPENING_BIDDERS.ID.eq(BID_OPENING_BIDDER_RANKINGS.BIDDER_ID))
            .where(table.toCondition())
            .orderBy(BID_OPENING_BIDDER_RANKINGS.RANK)
            .fetch { row ->
                RankedBidderReadModel(
                    rank = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.RANK]).toInt(),
                    bidder = row.toBidder(),
                    bidCount = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.BID_COUNT]),
                    firstPlaceCount = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.FIRST_PLACE_COUNT]),
                    expectedFirstPlaceCount = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.EXPECTED_FIRST_PLACE_COUNT]),
                    averageFirstPlaceCount = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.AVERAGE_FIRST_PLACE_COUNT]),
                    period =
                        BidOpeningPeriodReadModel(
                            firstOpenedAt = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.FIRST_OPENED_AT]),
                            lastOpenedAt = requireNotNull(row[BID_OPENING_BIDDER_RANKINGS.LAST_OPENED_AT]),
                        ),
                )
            }

    private fun BidderRankingTable.toCondition(): Condition =
        BID_OPENING_BIDDER_RANKINGS.MONTHS
            .eq(months.toShort())
            .and(BID_OPENING_BIDDER_RANKINGS.BID_TYPE.eq(storedBidType()))

    private fun BidderRankingTable.storedBidType(): String = bidType?.name ?: ALL_BID_TYPES

    private companion object {
        const val ALL_BID_TYPES = "ALL"
    }
}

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

/** 계산해 둔 개찰의 업체 배열을 한 SQL로 펼쳐 더하고, 순위표마다 통째로 바꾼다. */
@Repository
class BidderRankingPersistenceAdapter(
    private val dsl: DSLContext,
) : BidderRankingPort {
    override fun replace(
        table: BidderRankingTable,
        openedFrom: OffsetDateTime,
        minimumBidCount: Int,
        limit: Int,
    ) {
        dsl.transaction { configuration ->
            val tx = DSL.using(configuration)
            tx.deleteFrom(BID_OPENING_BIDDER_RANKINGS).where(table.toCondition()).execute()
            tx.execute(
                """
                INSERT INTO bid_opening_bidder_rankings
                    (months, bid_type, rank, bidder_id, bid_count, first_place_count, expected_first_place_count,
                     average_first_place_count, first_opened_at, last_opened_at)
                WITH openings AS (
                    SELECT * FROM bid_opening_analyses WHERE {0}
                ), bidders AS (
                    $BIDDER_TOTALS_OF_OPENINGS HAVING count(*) >= {1}
                )
                SELECT {2}, {3}, row_number() OVER (ORDER BY expected_count / average_count DESC, bidder_id), bidders.*,
                       (SELECT min(opened_at) FROM openings), (SELECT max(opened_at) FROM openings)
                FROM bidders
                ORDER BY 3
                LIMIT {4}
                """.trimIndent(),
                BidOpeningFilter(openedFrom, table.bidType).toCondition().and(isCalculated()),
                DSL.value(minimumBidCount),
                DSL.value(table.months.toShort()),
                DSL.value(table.storedBidType()),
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

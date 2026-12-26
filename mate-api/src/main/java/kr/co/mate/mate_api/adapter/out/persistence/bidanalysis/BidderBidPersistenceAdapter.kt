package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRivalReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_AGENCIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_BIDDERS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_FORECAST_OUTCOMES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal

/** 계산해 둔 개찰의 배열에서 한 업체의 자리를 찾아 읽는다. */
@Repository
class BidderBidPersistenceAdapter(
    private val dsl: DSLContext,
) : BidderBidReadPort {
    override fun findBidder(bidderId: Int): BidderReadModel? =
        selectBidders().where(BID_OPENING_BIDDERS.ID.eq(bidderId)).fetchOne { it.toBidder() }

    override fun findBidderByBusinessNumber(businessNumber: String): BidderReadModel? =
        selectBidders().where(BID_OPENING_BIDDERS.BUSINESS_NUMBER.eq(businessNumber)).fetchOne { it.toBidder() }

    override fun findBiddersByName(
        name: String,
        limit: Int,
    ): List<BidderReadModel> =
        selectBidders()
            .where(BID_OPENING_BIDDERS.COMPANY_NAME.containsIgnoreCase(name))
            .orderBy(
                BID_OPENING_BIDDERS.COMPANY_NAME.equalIgnoreCase(name).desc(),
                BID_OPENING_BIDDERS.COMPANY_NAME.startsWithIgnoreCase(name).desc(),
                BID_OPENING_BIDDERS.NAME_OPENED_AT.desc(),
                BID_OPENING_BIDDERS.ID,
            ).limit(limit)
            .fetch { it.toBidder() }

    override fun countBids(
        bidderIds: Collection<Int>,
        filter: BidOpeningFilter,
    ): Map<Int, Int> {
        if (bidderIds.isEmpty()) return emptyMap()
        val bidders = DSL.unnest(bidderIds.toTypedArray()).asTable("bidders", "id")
        val bidderId = requireNotNull(bidders.field("id", Int::class.java))
        val isBid = BID_OPENING_ANALYSES.BIDDER_IDS.contains(DSL.array(bidderId))
        val bids =
            DSL
                .selectCount()
                .from(BID_OPENING_ANALYSES)
                .where(isBid)
                .and(filter.toCondition())
        return dsl
            .select(bidderId, DSL.field(bids))
            .from(bidders)
            .fetch()
            .associate { it.value1() to it.value2() }
    }

    private fun selectBidders() = dsl.select(STORED_BIDDER_FIELDS).from(BID_OPENING_BIDDERS)

    override fun findPeriod(filter: BidOpeningFilter): BidOpeningPeriodReadModel? {
        val first = DSL.min(BID_OPENING_ANALYSES.OPENED_AT)
        val last = DSL.max(BID_OPENING_ANALYSES.OPENED_AT)
        val row =
            dsl
                .select(first, last)
                .from(BID_OPENING_ANALYSES)
                .where(filter.toCondition())
                .and(isCalculated())
                .fetchSingle()
        return row[first]?.let { BidOpeningPeriodReadModel(it, requireNotNull(row[last])) }
    }

    override fun findBids(
        bidderId: Int,
        filter: BidOpeningFilter,
    ): List<BidderBidReadModel> {
        val mine = StoredBidderColumns(bidderId)
        return dsl
            .select(
                BID_OPENING_ANALYSES.BID_RESULT_ID,
                BID_OPENING_ANALYSES.BID_NOTICE_ID,
                BID_NOTICES.NOTICE_NAME,
                BID_OPENING_ANALYSES.AGENCY_ID,
                BID_OPENING_AGENCIES.NAME,
                BID_OPENING_ANALYSES.OPENED_AT,
                BID_OPENING_ANALYSES.PLANNED_PRICE_RATE,
                BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE,
            ).select(mine.fields)
            .select(BID_OPENING_FORECAST_OUTCOMES.fields().toList())
            .from(BID_OPENING_ANALYSES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .join(BID_OPENING_AGENCIES)
            .on(BID_OPENING_AGENCIES.ID.eq(BID_OPENING_ANALYSES.AGENCY_ID))
            .leftJoin(BID_OPENING_FORECAST_OUTCOMES)
            .on(isCurrentForecastOutcome())
            .where(isBidBy(bidderId))
            .and(filter.toCondition())
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
            .fetch { row ->
                BidderBidReadModel(
                    bidResultId = requireNotNull(row[BID_OPENING_ANALYSES.BID_RESULT_ID]),
                    bidNoticeId = requireNotNull(row[BID_OPENING_ANALYSES.BID_NOTICE_ID]),
                    noticeName = requireNotNull(row[BID_NOTICES.NOTICE_NAME]),
                    agencyId = requireNotNull(row[BID_OPENING_ANALYSES.AGENCY_ID]),
                    agencyName = requireNotNull(row[BID_OPENING_AGENCIES.NAME]),
                    openedAt = requireNotNull(row[BID_OPENING_ANALYSES.OPENED_AT]),
                    companyCount = requireNotNull(row[BID_OPENING_ANALYSES.COMPANY_COUNT]),
                    calculation =
                        mine.read(row)?.let { standing ->
                            BidderBidReadModel.Calculation(
                                plannedPriceRate = requireNotNull(row[BID_OPENING_ANALYSES.PLANNED_PRICE_RATE]).toRate(),
                                reservePriceRange = row[BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE]?.toInt(),
                                mine = standing,
                                forecast = row.toForecastStanding(),
                            )
                        },
                )
            }
    }

    override fun countBidsByRateBand(
        bidderId: Int,
        filter: BidOpeningFilter,
        edges: List<BigDecimal>,
    ): List<Int> = dsl.countBidsByRateBand(isBidBy(bidderId).and(filter.toCondition()), edges)

    /**
     * 이 업체의 자리를 먼저 한 번만 구해 둔다(MATERIALIZED). 한 쿼리로 합쳐지면 상대 업체마다 배열을 처음부터 다시 훑어 수십 초가 걸린다.
     */
    override fun findRivals(
        bidderId: Int,
        filter: BidOpeningFilter,
        limit: Int,
    ): List<BidderRivalReadModel> =
        dsl
            .fetch(
                """
                WITH mine AS MATERIALIZED (
                    SELECT bidder_ids, company_count, below_minimum_count, array_position(bidder_ids, {0}) AS place
                    FROM bid_opening_analyses
                    WHERE {1}
                ), standings AS (
                    SELECT item.bidder_id,
                           CASE WHEN mine.place > below_minimum_count THEN mine.place - below_minimum_count
                                ELSE company_count + 1 - mine.place END AS mine_order,
                           CASE WHEN item.place > below_minimum_count THEN item.place - below_minimum_count
                                ELSE company_count + 1 - item.place END AS rival_order
                    FROM mine CROSS JOIN LATERAL unnest(mine.bidder_ids) WITH ORDINALITY AS item(bidder_id, place)
                    WHERE item.bidder_id <> {0}
                ), rivals AS (
                    SELECT bidder_id, count(*) AS met_count, count(*) FILTER (WHERE mine_order < rival_order) AS ahead_count
                    FROM standings GROUP BY bidder_id ORDER BY met_count DESC, bidder_id LIMIT {2}
                )
                SELECT rivals.bidder_id, coalesce(bidder.company_name, '$UNKNOWN_COMPANY_NAME') AS company_name,
                       rivals.met_count, rivals.ahead_count
                FROM rivals JOIN bid_opening_bidders bidder ON bidder.id = rivals.bidder_id
                ORDER BY rivals.met_count DESC, rivals.bidder_id
                """.trimIndent(),
                DSL.value(bidderId),
                isBidBy(bidderId).and(filter.toCondition()).and(isCalculated()),
                DSL.value(limit),
            ).map {
                BidderRivalReadModel(
                    bidderId = it.get("bidder_id", Int::class.java),
                    companyName = it.get("company_name", String::class.java),
                    metCount = it.get("met_count", Int::class.java),
                    aheadCount = it.get("ahead_count", Int::class.java),
                )
            }

    override fun findBidAmounts(
        bidderId: Int,
        bidResultIds: Collection<Long>,
    ): Map<Long, BigDecimal> {
        if (bidResultIds.isEmpty()) return emptyMap()
        val businessNumber = DSL.replace(BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_BUSINESS_NO, "-", "")
        val bidAmount = DSL.min(BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT)
        return dsl
            .select(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID, bidAmount)
            .from(BID_NOTICE_RESULT_PARTICIPANTS)
            .join(BID_OPENING_BIDDERS)
            .on(BID_OPENING_BIDDERS.BUSINESS_NUMBER.eq(businessNumber))
            .join(BID_OPENING_ANALYSES)
            .on(BID_OPENING_ANALYSES.BID_RESULT_ID.eq(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID))
            .where(BID_OPENING_BIDDERS.ID.eq(bidderId))
            .and(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.`in`(bidResultIds))
            .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
            .and(BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT.gt(BigDecimal.ZERO))
            // 계산한 뒤에 바뀐 금액은 저장해 둔 순위, 확률과 맞지 않는다.
            .and(BID_NOTICE_RESULT_PARTICIPANTS.UPDATED_AT.le(BID_OPENING_ANALYSES.SOURCE_UPDATED_AT))
            .groupBy(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID)
            .fetch()
            .associate { requireNotNull(it[BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID]) to requireNotNull(it[bidAmount]) }
    }

    private fun isBidBy(bidderId: Int): Condition = BID_OPENING_ANALYSES.BIDDER_IDS.contains(arrayOf(bidderId))
}

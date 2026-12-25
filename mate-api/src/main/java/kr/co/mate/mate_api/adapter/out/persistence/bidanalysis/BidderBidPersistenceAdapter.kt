package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_AGENCIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_BIDDERS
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
                BID_OPENING_ANALYSES.BID_NOTICE_ID,
                BID_NOTICES.NOTICE_NAME,
                BID_OPENING_ANALYSES.AGENCY_ID,
                BID_OPENING_AGENCIES.NAME,
                BID_OPENING_ANALYSES.OPENED_AT,
                BID_OPENING_ANALYSES.PLANNED_PRICE_RATE,
            ).select(mine.fields)
            .from(BID_OPENING_ANALYSES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .join(BID_OPENING_AGENCIES)
            .on(BID_OPENING_AGENCIES.ID.eq(BID_OPENING_ANALYSES.AGENCY_ID))
            .where(isBidBy(bidderId))
            .and(filter.toCondition())
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
            .fetch { row ->
                BidderBidReadModel(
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
                                mine = standing,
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

    private fun isBidBy(bidderId: Int): Condition = BID_OPENING_ANALYSES.BIDDER_IDS.contains(arrayOf(bidderId))
}

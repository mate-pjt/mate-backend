package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyBiddersReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_AGENCIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.math.RoundingMode

/** 계산해 둔 개찰을 발주기관으로 골라 읽는다. */
@Repository
class AgencyOpeningPersistenceAdapter(
    private val dsl: DSLContext,
) : AgencyOpeningReadPort {
    override fun findAgencies(
        filter: BidOpeningFilter,
        keyword: String?,
        limit: Int,
    ): List<AgencyReadModel> {
        val openingCount = DSL.count()
        // 짝수 개면 가운데 두 값 중 큰 값을 고른다. 한 기관의 분석이 고르는 중앙값과 같다.
        val medianCompanyCount = DSL.percentileDisc(0.5).withinGroupOrderBy(BID_OPENING_ANALYSES.COMPANY_COUNT.desc())
        val averageRate = DSL.avg(BID_OPENING_ANALYSES.PLANNED_PRICE_RATE)
        return dsl
            .select(BID_OPENING_AGENCIES.ID, BID_OPENING_AGENCIES.NAME, openingCount, medianCompanyCount, averageRate)
            .from(BID_OPENING_ANALYSES)
            .join(BID_OPENING_AGENCIES)
            .on(BID_OPENING_AGENCIES.ID.eq(BID_OPENING_ANALYSES.AGENCY_ID))
            .where(filter.toCondition())
            .and(isCalculated())
            .and(keyword?.let { BID_OPENING_AGENCIES.NAME.containsIgnoreCase(it) } ?: DSL.noCondition())
            .groupBy(BID_OPENING_AGENCIES.ID)
            .orderBy(openingCount.desc(), BID_OPENING_AGENCIES.ID)
            .limit(limit)
            .fetch { row ->
                AgencyReadModel(
                    agencyId = requireNotNull(row[BID_OPENING_AGENCIES.ID]),
                    agencyName = requireNotNull(row[BID_OPENING_AGENCIES.NAME]),
                    openingCount = row[openingCount],
                    medianCompanyCount = row[medianCompanyCount].toInt(),
                    averageRate = row[averageRate].setScale(0, RoundingMode.HALF_UP).toInt().toRate(),
                )
            }
    }

    override fun findAgencyName(agencyId: Int): String? =
        dsl
            .select(BID_OPENING_AGENCIES.NAME)
            .from(BID_OPENING_AGENCIES)
            .where(BID_OPENING_AGENCIES.ID.eq(agencyId))
            .fetchOne(BID_OPENING_AGENCIES.NAME)

    /** 실제 1순위는 배열에서 하한선 미달 바로 다음 자리다. 그 자리가 예정가격을 넘은 업체면 1순위가 없던 개찰이다. */
    override fun findOpenings(
        agencyId: Int,
        filter: BidOpeningFilter,
    ): List<AgencyOpeningReadModel> {
        val firstPlace = BID_OPENING_ANALYSES.BELOW_MINIMUM_COUNT.plus(1)
        val hasFirstPlace =
            DSL.field(firstPlace.le(BID_OPENING_ANALYSES.COMPANY_COUNT.minus(BID_OPENING_ANALYSES.ABOVE_PLANNED_PRICE_COUNT)))
        val firstPlaceRate = DSL.arrayGet(BID_OPENING_ANALYSES.BID_RATES, firstPlace)
        return dsl
            .select(
                BID_OPENING_ANALYSES.BID_NOTICE_ID,
                BID_NOTICES.NOTICE_NAME,
                BID_OPENING_ANALYSES.OPENED_AT,
                BID_OPENING_ANALYSES.COMPANY_COUNT,
                BID_OPENING_ANALYSES.PLANNED_PRICE_RATE,
                BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE,
                BID_OPENING_ANALYSES.DRAWN_NUMBERS,
                hasFirstPlace,
                firstPlaceRate,
            ).from(BID_OPENING_ANALYSES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .where(isOpenedBy(agencyId, filter))
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
            .fetch { row ->
                AgencyOpeningReadModel(
                    bidNoticeId = requireNotNull(row[BID_OPENING_ANALYSES.BID_NOTICE_ID]),
                    noticeName = requireNotNull(row[BID_NOTICES.NOTICE_NAME]),
                    openedAt = requireNotNull(row[BID_OPENING_ANALYSES.OPENED_AT]),
                    companyCount = requireNotNull(row[BID_OPENING_ANALYSES.COMPANY_COUNT]),
                    plannedPriceRate = requireNotNull(row[BID_OPENING_ANALYSES.PLANNED_PRICE_RATE]).toRate(),
                    reservePriceRange = row[BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE]?.toInt(),
                    drawnNumbers = row[BID_OPENING_ANALYSES.DRAWN_NUMBERS]?.filterNotNull().orEmpty(),
                    firstPlaceRate = if (row[hasFirstPlace] == true) requireNotNull(row[firstPlaceRate]).toRate() else null,
                )
            }
    }

    override fun countBidsByRateBand(
        agencyId: Int,
        filter: BidOpeningFilter,
        edges: List<BigDecimal>,
    ): List<Int> = dsl.countBidsByRateBand(isOpenedBy(agencyId, filter), edges)

    override fun findBidders(
        agencyId: Int,
        filter: BidOpeningFilter,
        limit: Int,
    ): AgencyBiddersReadModel {
        val rows =
            dsl.fetch(
                """
                WITH openings AS (
                    SELECT * FROM bid_opening_analyses WHERE {0}
                ), bidders AS (
                    $BIDDER_TOTALS_OF_OPENINGS
                ), regulars AS (
                    SELECT bidders.*, count(*) OVER () AS total_bidder_count, sum(bid_count) OVER () AS total_bid_count,
                           sum(first_place_count) OVER () AS total_first_place_count,
                           coalesce(sum(first_place_count) FILTER (WHERE first_place_count > 1) OVER (), 0) AS repeated_first_place_count
                    FROM bidders ORDER BY bid_count DESC, bidder_id LIMIT {1}
                )
                SELECT regulars.*, coalesce(bidder.company_name, '$UNKNOWN_COMPANY_NAME') AS company_name
                FROM regulars JOIN bid_opening_bidders bidder ON bidder.id = regulars.bidder_id
                ORDER BY regulars.bid_count DESC, regulars.bidder_id
                """.trimIndent(),
                isOpenedBy(agencyId, filter),
                DSL.value(limit),
            )

        fun total(column: String): Int = rows.firstOrNull()?.get(column, Int::class.java) ?: 0
        return AgencyBiddersReadModel(
            bidderCount = total("total_bidder_count"),
            bidCount = total("total_bid_count"),
            firstPlaceCount = total("total_first_place_count"),
            repeatedFirstPlaceCount = total("repeated_first_place_count"),
            regulars =
                rows.map {
                    AgencyBiddersReadModel.Regular(
                        bidderId = it.get("bidder_id", Int::class.java),
                        companyName = it.get("company_name", String::class.java),
                        bidCount = it.get("bid_count", Int::class.java),
                        firstPlaceCount = it.get("first_place_count", Int::class.java),
                        expectedFirstPlaceCount = it.get("expected_count", Double::class.java),
                        averageFirstPlaceCount = it.get("average_count", Double::class.java),
                    )
                },
        )
    }

    private fun isOpenedBy(
        agencyId: Int,
        filter: BidOpeningFilter,
    ): Condition =
        BID_OPENING_ANALYSES.AGENCY_ID
            .eq(agencyId)
            .and(filter.toCondition())
            .and(isCalculated())
}

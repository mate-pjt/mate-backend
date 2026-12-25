package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import org.springframework.jdbc.core.JdbcTemplate
import java.time.OffsetDateTime

/** 계산해 둔 개찰을 넣는다. 수집 원문은 만들지 않으므로 부르는 테스트의 transaction 안에서만 참조 검사를 끈다. */
internal class StoredBidOpeningFixture(
    private val jdbc: JdbcTemplate,
) {
    init {
        jdbc.execute("SET LOCAL session_replication_role = replica")
    }

    /** 개찰 하나에 낸 투찰이다. */
    data class Bid(
        val bidderId: Int?,
        val rate: Int = 1_000_000,
        val openingRank: Int? = null,
        val combinationCount: Int = 0,
        val sameAmountCount: Int = 1,
    )

    fun insertBidder(
        id: Int,
        name: String?,
        nameOpenedAt: OffsetDateTime? = OffsetDateTime.parse("2026-12-01T02:00:00Z"),
    ) {
        jdbc.update(
            "INSERT INTO bid_opening_bidders (id, business_number, company_name, name_opened_at) VALUES (?, lpad(?::text, 10, '9'), ?, ?)",
            id,
            id,
            name,
            nameOpenedAt,
        )
    }

    fun insertAgency(
        id: Int,
        name: String,
    ) {
        jdbc.update("INSERT INTO bid_opening_agencies (id, name) VALUES (?, ?)", id, name)
    }

    /**
     * 계산한 개찰을 넣는다.
     *
     * @param bids 하한선 미달, 1순위를 겨룬 업체, 예정가격을 넘은 업체 순서
     * @return 회차 ID. 공고 ID는 여기에 1,000을 더한 값이다.
     */
    fun insertOpening(
        id: Long,
        openedAt: OffsetDateTime,
        bids: List<Bid>,
        belowMinimumCount: Int = 0,
        abovePlannedPriceCount: Int = 0,
        plannedPriceRate: Int = 1_002_818,
        reservePriceRange: Int? = 3,
        drawnNumbers: List<Int>? = listOf(1, 2, 3, 4),
        agencyId: Int = 1,
        bidType: String = "CONSTRUCTION",
        regionName: String? = null,
        isCalculated: Boolean = true,
    ): Long {
        val noticeId = id + 1_000
        jdbc.update(
            """
            INSERT INTO bid_notices (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, ?, '000', ?, ?, 'NORMAL')
            """,
            noticeId,
            "ANALYSIS-$noticeId",
            "공고 $noticeId",
            bidType,
        )
        jdbc.update(
            """
            INSERT INTO bid_opening_analyses
                (bid_result_id, bid_notice_id, agency_id, bid_type, region_name, opened_at, status, company_count, bidder_ids,
                 opening_ranks, bid_rates, combination_counts, same_amount_counts, below_minimum_count, above_planned_price_count,
                 base_amount, a_value, planned_price_rate, reserve_price_range, drawn_numbers, source_updated_at, analyzed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::int[], ?::int[], ?::int[], ?::int[], ?::int[], ?, ?, ?, ?, ?, ?, ?::int[], now(), now())
            """,
            id,
            noticeId,
            agencyId,
            bidType,
            regionName,
            openedAt,
            if (isCalculated) "AVAILABLE" else "A_VALUE_UNKNOWN",
            bids.size,
            bids.map { it.bidderId }.toSqlArray(),
            bids.map { it.openingRank }.toSqlArray().takeIf { isCalculated },
            bids.map { it.rate }.toSqlArray().takeIf { isCalculated },
            bids.map { it.combinationCount }.toSqlArray().takeIf { isCalculated },
            bids.map { it.sameAmountCount }.toSqlArray().takeIf { isCalculated },
            belowMinimumCount.takeIf { isCalculated },
            abovePlannedPriceCount.takeIf { isCalculated },
            100_000_000.takeIf { isCalculated },
            0.takeIf { isCalculated },
            plannedPriceRate.takeIf { isCalculated },
            reservePriceRange.takeIf { isCalculated },
            drawnNumbers?.toSqlArray().takeIf { isCalculated },
        )
        return id
    }

    private fun List<Int?>.toSqlArray(): String = joinToString(",", "{", "}") { it?.toString() ?: "NULL" }
}

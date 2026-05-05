package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.domain.bid.entity.BidNotice
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.core.namedparam.SqlParameterSource
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Clock
import java.time.LocalDateTime

@Repository
class BidNoticeBulkRepositoryImpl(
    private val namedJdbcTemplate: NamedParameterJdbcTemplate,
    private val clock: Clock,
) : BidNoticeBulkRepository {
    override fun bulkInsert(notices: List<BidNotice>) {
        if (notices.isEmpty()) return

        val now = LocalDateTime.now(clock)

        val params =
            notices
                .map { toParameterSource(it, now) }
                .toTypedArray<SqlParameterSource>()

        namedJdbcTemplate.batchUpdate(BULK_INSERT_SQL, params)
    }

    private fun toParameterSource(
        notice: BidNotice,
        now: LocalDateTime,
    ): MapSqlParameterSource =
        MapSqlParameterSource()
            .addValue("bidNtceNo", notice.bidNtceNo)
            .addValue("bidNtceOrd", notice.bidNtceOrd)
            .addValue("noticeName", notice.noticeName)
            .addValue("bidType", notice.bidType.name)
            .addValue("status", notice.status.name)
            .addValue("bidBeginDate", toTimestamp(notice.bidBeginDate))
            .addValue("bidEndDate", toTimestamp(notice.bidEndDate))
            .addValue("openDate", toTimestamp(notice.openDate))
            .addValue("orderAgencyName", notice.orderAgencyName)
            .addValue("demandAgencyName", notice.demandAgencyName)
            .addValue("orderingRegionName", notice.orderingRegionName)
            .addValue("budgetAmount", notice.budgetAmount?.amount)
            .addValue("estimatedPrice", notice.estimatedPrice?.amount)
            .addValue("isLocalRestricted", notice.isLocalRestricted)
            .addValue("isPqRequired", notice.isPqRequired)
            .addValue("isJointVentureMandatory", notice.isJointVentureMandatory)
            .addValue("isDetailedBid", notice.isDetailedBid)
            .addValue("bidMethod", notice.bidMethod)
            .addValue("hasAValue", notice.isHasAValue)
            .addValue("isIndustryRestricted", notice.isIndustryRestricted)
            .addValue("isSiteExplanationRequired", notice.isSiteExplanationRequired)
            .addValue("isPerformanceRecordRequired", notice.isPerformanceRecordRequired)
            .addValue("isCrossMarketAllowed", notice.isCrossMarketAllowed)
            .addValue("createdAt", Timestamp.valueOf(now))
            .addValue("updatedAt", Timestamp.valueOf(now))

    private fun toTimestamp(dateTime: LocalDateTime?): Timestamp? = dateTime?.let { Timestamp.valueOf(it) }

    companion object {
        private val BULK_INSERT_SQL =
            """
            INSERT INTO bid_notices (
                bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status,
                bid_begin_date, bid_end_date, open_date,
                order_agency_name, demand_agency_name, ordering_region_name,
                budget_amount, estimated_price,
                is_local_restricted, is_pq_required, is_joint_venture_mandatory, is_detailed_bid,
                bid_method,
                has_a_value, is_industry_restricted, is_site_explanation_required,
                is_performance_record_required, is_cross_market_allowed,
                created_at, updated_at
            ) VALUES (
                :bidNtceNo, :bidNtceOrd, :noticeName, :bidType, :status,
                :bidBeginDate, :bidEndDate, :openDate,
                :orderAgencyName, :demandAgencyName, :orderingRegionName,
                :budgetAmount, :estimatedPrice,
                :isLocalRestricted, :isPqRequired, :isJointVentureMandatory, :isDetailedBid,
                :bidMethod,
                :hasAValue, :isIndustryRestricted, :isSiteExplanationRequired,
                :isPerformanceRecordRequired, :isCrossMarketAllowed,
                :createdAt, :updatedAt
            )
            """.trimIndent()
    }
}

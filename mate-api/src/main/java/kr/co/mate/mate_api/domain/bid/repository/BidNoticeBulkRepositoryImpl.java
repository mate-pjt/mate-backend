package kr.co.mate.mate_api.domain.bid.repository;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class BidNoticeBulkRepositoryImpl implements BidNoticeBulkRepository {

    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    private static final String BULK_INSERT_SQL = """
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
            """;

    @Override
    public void bulkInsert(List<BidNotice> notices) {
        if (notices.isEmpty()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();

        SqlParameterSource[] params = notices.stream()
                .map(notice -> toParameterSource(notice, now))
                .toArray(SqlParameterSource[]::new);

        namedJdbcTemplate.batchUpdate(BULK_INSERT_SQL, params);
    }

    private MapSqlParameterSource toParameterSource(BidNotice notice, LocalDateTime now) {
        return new MapSqlParameterSource()
                .addValue("bidNtceNo", notice.getBidNtceNo())
                .addValue("bidNtceOrd", notice.getBidNtceOrd())
                .addValue("noticeName", notice.getNoticeName())
                .addValue("bidType", notice.getBidType().name())
                .addValue("status", notice.getStatus().name())
                .addValue("bidBeginDate", toTimestamp(notice.getBidBeginDate()))
                .addValue("bidEndDate", toTimestamp(notice.getBidEndDate()))
                .addValue("openDate", toTimestamp(notice.getOpenDate()))
                .addValue("orderAgencyName", notice.getOrderAgencyName())
                .addValue("demandAgencyName", notice.getDemandAgencyName())
                .addValue("orderingRegionName", notice.getOrderingRegionName())
                .addValue("budgetAmount", notice.getBudgetAmount() != null ? notice.getBudgetAmount().getAmount() : null)
                .addValue("estimatedPrice", notice.getEstimatedPrice() != null ? notice.getEstimatedPrice().getAmount() : null)
                .addValue("isLocalRestricted", notice.isLocalRestricted())
                .addValue("isPqRequired", notice.isPqRequired())
                .addValue("isJointVentureMandatory", notice.isJointVentureMandatory())
                .addValue("isDetailedBid", notice.isDetailedBid())
                .addValue("bidMethod", notice.getBidMethod())
                .addValue("hasAValue", notice.isHasAValue())
                .addValue("isIndustryRestricted", notice.isIndustryRestricted())
                .addValue("isSiteExplanationRequired", notice.isSiteExplanationRequired())
                .addValue("isPerformanceRecordRequired", notice.isPerformanceRecordRequired())
                .addValue("isCrossMarketAllowed", notice.isCrossMarketAllowed())
                .addValue("createdAt", Timestamp.valueOf(now))
                .addValue("updatedAt", Timestamp.valueOf(now));
    }

    private Timestamp toTimestamp(LocalDateTime dateTime) {
        return dateTime != null ? Timestamp.valueOf(dateTime) : null;
    }
}

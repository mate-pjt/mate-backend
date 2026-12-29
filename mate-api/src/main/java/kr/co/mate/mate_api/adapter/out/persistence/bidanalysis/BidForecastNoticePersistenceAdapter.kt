package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.adapter.out.persistence.bid.bidNoticeClosingAt
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeListRowQuerySpecFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.toListQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListSort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticePageReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastNoticeReadPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecast
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 저장한 예측이 있는 공고를 공고 목록과 같은 조건으로 고른다. */
@Repository
internal class BidForecastNoticePersistenceAdapter(
    private val dsl: DSLContext,
    private val notices: BiddableNoticeConditionFactory,
    private val listConditions: PublicBidNoticeListRowQuerySpecFactory,
) : BidForecastNoticeReadPort {
    override fun findPage(query: BidForecastNoticePageQuery): BidForecastNoticePageReadModel {
        val source = BID_NOTICES.join(BID_NOTICE_RATE_FORECASTS).on(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
        val condition = conditionOf(query)
        val agencyName = DSL.coalesce(DSL.nullif(BID_NOTICES.DEMAND_AGENCY_NAME, ""), DSL.nullif(BID_NOTICES.ORDER_AGENCY_NAME, ""))
        val closesAt = bidNoticeClosingAt()
        val page =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.NOTICE_NAME, BID_NOTICES.BID_TYPE, agencyName, closesAt)
                .from(source)
                .where(condition)
                .orderBy(orderOf(query.sort) + listOf(closesAt.asc(), BID_NOTICES.ID.asc()))
                .limit(query.size)
                .offset(query.page.toLong() * query.size)
                .fetch { row ->
                    BidForecastNoticePageReadModel.Notice(
                        bidNoticeId = requireNotNull(row[BID_NOTICES.ID]),
                        noticeName = requireNotNull(row[BID_NOTICES.NOTICE_NAME]),
                        bidType = BidType.valueOf(requireNotNull(row[BID_NOTICES.BID_TYPE])),
                        agencyName = row[agencyName],
                        closesAt = requireNotNull(row[closesAt]),
                    )
                }
        return BidForecastNoticePageReadModel(page, totalElements = dsl.fetchCount(source, condition))
    }

    private fun conditionOf(query: BidForecastNoticePageQuery): Condition =
        notices
            .isOpen(query.now)
            .and(listConditions.noticeCondition(query.filter.toListQuery(query.now, query.keyword)))
            .and(query.bidType?.let { BID_NOTICES.BID_TYPE.eq(it.name) } ?: DSL.noCondition())
            .and(BID_NOTICE_RATE_FORECASTS.IS_BACKTEST.isFalse)
            .and(BID_NOTICE_RATE_FORECASTS.SIMILAR_OPENING_COUNT.ge(RateForecast.MINIMUM_SIMILAR_OPENINGS))

    /** 마감이 빠른 순서는 모든 정렬의 마지막 기준이라 여기에 넣지 않는다. */
    private fun orderOf(sort: BidForecastListSort): List<SortField<*>> =
        when (sort) {
            BidForecastListSort.CLOSING_SOON -> emptyList()
            BidForecastListSort.AVERAGE_MULTIPLE ->
                listOf(BID_NOTICE_RATE_FORECASTS.FIRST_PLACE_PROBABILITY.div(BID_NOTICE_RATE_FORECASTS.AVERAGE_PROBABILITY).desc())
            BidForecastListSort.FIRST_PLACE_PROBABILITY -> listOf(BID_NOTICE_RATE_FORECASTS.FIRST_PLACE_PROBABILITY.desc())
        }
}

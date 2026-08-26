package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregate
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeFilterConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCurrentConditionBuilder
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.SortField
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/** 공개 공고 조건과 기존 관리자 확장 조건을 재사용 가능한 jOOQ query spec으로 조립한다. */
@Component
class BidNoticeQuerySpecFactory(
    private val clock: Clock,
    private val commonConditionFactory: BidNoticeCommonConditionFactory,
    private val progressConditionFactory: BidNoticeProgressConditionFactory,
    private val adminFilterFactory: AdminBidNoticeFilterConditionFactory,
    private val finalIndustryConditionBuilder: BidNoticeFinalIndustryConditionBuilder,
    private val participationRegionConditionBuilder: BidNoticeParticipationRegionCurrentConditionBuilder,
) {
    /** 공고 공통 조건에 query가 보유한 기존 관리자 확장 조건을 선택적으로 결합한다. */
    fun condition(
        query: BidNoticePageQuery,
        baseAmountAggregate: AdminBidNoticeBaseAmountAggregate?,
    ): Condition {
        var condition = commonConditionFactory.condition(query.keyword, query.bidTypes, query.contractMethods)
        if (query.statuses.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.STATUS.`in`(query.statuses.map { it.name }))
        }
        if (query.progressStates.isNotEmpty()) {
            condition =
                condition.and(
                    query.progressStates
                        .map { progressConditionFactory.condition(it, query.requestedAt) }
                        .reduce(Condition::or),
                )
        }
        if (query.regionCodes.isNotEmpty()) {
            condition = condition.and(participationRegionConditionBuilder.codeExists(query.regionCodes))
        }
        if (query.industryCodes.isNotEmpty()) {
            condition = condition.and(finalIndustryConditionBuilder.codeExists(query.industryCodes))
        }
        query.noticePublishedFrom?.let { condition = condition.and(BID_NOTICES.NOTICE_PUBLISHED_AT.ge(it.startOfDay())) }
        query.noticePublishedTo?.let { condition = condition.and(BID_NOTICES.NOTICE_PUBLISHED_AT.lt(it.nextDayStart())) }
        query.bidCloseFrom?.let { condition = condition.and(BID_NOTICES.BID_END_DATE.ge(it.startOfDay())) }
        query.bidCloseTo?.let { condition = condition.and(BID_NOTICES.BID_END_DATE.lt(it.nextDayStart())) }
        query.estimatedPriceMin?.let { condition = condition.and(BID_NOTICES.ESTIMATED_PRICE.ge(it)) }
        query.estimatedPriceMax?.let { condition = condition.and(BID_NOTICES.ESTIMATED_PRICE.le(it)) }

        return query.adminQuery?.let {
            condition.and(adminFilterFactory.condition(it, query.requestedAt, baseAmountAggregate))
        } ?: condition
    }

    /** 공개 목록 또는 기존 관리자 목록의 정렬 계약을 선택한다. */
    fun orderFields(
        query: BidNoticePageQuery,
        baseAmountAggregate: AdminBidNoticeBaseAmountAggregate?,
    ): List<SortField<*>> =
        query.adminQuery?.let { adminFilterFactory.sortFields(it, baseAmountAggregate) }
            ?: when (query.sort) {
                BidNoticeListSort.BID_CLOSE_ASC ->
                    listOf(BID_NOTICES.BID_END_DATE.asc().nullsLast(), BID_NOTICES.ID.desc())
                BidNoticeListSort.NOTICE_PUBLISHED_DESC ->
                    listOf(BID_NOTICES.NOTICE_PUBLISHED_AT.desc().nullsLast(), BID_NOTICES.ID.desc())
                BidNoticeListSort.ESTIMATED_PRICE_ASC ->
                    listOf(BID_NOTICES.ESTIMATED_PRICE.asc().nullsLast(), BID_NOTICES.ID.desc())
                BidNoticeListSort.ESTIMATED_PRICE_DESC ->
                    listOf(BID_NOTICES.ESTIMATED_PRICE.desc().nullsLast(), BID_NOTICES.ID.desc())
                BidNoticeListSort.RESULT_OPEN_DESC ->
                    throw IllegalArgumentException("결과 개찰일 정렬은 분류 행 목록에서만 사용합니다.")
            }

    private fun LocalDate.startOfDay(): OffsetDateTime = atStartOfDay(clock.zone).toOffsetDateTime()

    private fun LocalDate.nextDayStart(): OffsetDateTime = plusDays(1).atStartOfDay(clock.zone).toOffsetDateTime()
}

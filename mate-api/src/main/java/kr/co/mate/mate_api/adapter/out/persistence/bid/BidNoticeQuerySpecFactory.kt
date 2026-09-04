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

/** 일반 사용자와 관리자가 공고 목록을 조회할 때 적용할 데이터베이스 검색 조건을 만든다. */
@Component
class BidNoticeQuerySpecFactory(
    private val clock: Clock,
    private val commonConditionFactory: BidNoticeCommonConditionFactory,
    private val progressConditionFactory: BidNoticeProgressConditionFactory,
    private val adminFilterFactory: AdminBidNoticeFilterConditionFactory,
    private val finalIndustryConditionBuilder: BidNoticeFinalIndustryConditionBuilder,
    private val participationRegionConditionBuilder: BidNoticeParticipationRegionCurrentConditionBuilder,
    private val publicationConditionFactory: BidNoticeUserPublicationConditionFactory,
) {
    /**
     * 공통 검색 조건에 관리자 전용 조건 또는 사용자 공개 조건 중 하나만 더한다.
     *
     * @param query 공통 검색 조건과 관리자 분기 여부를 가진 목록 조회 조건
     * @param baseAmountAggregate 관리자가 금액으로 검색할 때 사용할 기초금액 집계표. 금액 조건이 없으면 null
     * @return 관리자 조회에는 관리자 전용 조건을, 사용자 조회에는 공개된 공고만 남기는 조건을 더한 데이터베이스 검색 조건
     */
    fun condition(
        query: BidNoticePageQuery,
        baseAmountAggregate: AdminBidNoticeBaseAmountAggregate?,
    ): Condition {
        val condition = commonCondition(query)
        return query.adminQuery?.let {
            condition.and(adminFilterFactory.condition(it, query.requestedAt, baseAmountAggregate))
        } ?: condition.and(publicationConditionFactory.existsFor(BID_NOTICES.ID))
    }

    /** 사용자와 관리자 목록이 공유하는 공고 자체 조건만 만들고 경로별 공개·관리자 조건은 추가하지 않는다. */
    internal fun commonCondition(query: BidNoticePageQuery): Condition {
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

        return condition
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

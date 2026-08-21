package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregate
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeFilterConditionFactory
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import org.jooq.Condition
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/** 공개 공고 조건과 기존 관리자 확장 조건을 재사용 가능한 jOOQ query spec으로 조립한다. */
@Component
class BidNoticeQuerySpecFactory(
    private val clock: Clock,
    private val adminFilterFactory: AdminBidNoticeFilterConditionFactory,
    private val finalIndustryConditionBuilder: BidNoticeFinalIndustryConditionBuilder,
) {
    /** 공고 공통 조건에 query가 보유한 기존 관리자 확장 조건을 선택적으로 결합한다. */
    fun condition(
        query: BidNoticePageQuery,
        baseAmountAggregate: AdminBidNoticeBaseAmountAggregate?,
    ): Condition {
        var condition = BID_NOTICES.DELETED_AT.isNull

        query.normalizedKeyword()?.let { keyword ->
            condition =
                condition.and(
                    BID_NOTICES.NOTICE_NAME
                        .containsIgnoreCase(keyword)
                        .or(BID_NOTICES.ORDER_AGENCY_NAME.containsIgnoreCase(keyword))
                        .or(BID_NOTICES.DEMAND_AGENCY_NAME.containsIgnoreCase(keyword))
                        .or(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(keyword)),
                )
        }
        if (query.bidTypes.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.BID_TYPE.`in`(query.bidTypes.map { it.name }))
        }
        if (query.statuses.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.STATUS.`in`(query.statuses.map { it.name }))
        }
        if (query.progressStates.isNotEmpty()) {
            condition = condition.and(query.progressStates.map { progressCondition(query, it) }.reduce(Condition::or))
        }
        if (query.regionCodes.isNotEmpty()) {
            condition = condition.and(regionExistsCondition(query.regionCodes))
        }
        if (query.industryCodes.isNotEmpty()) {
            condition = condition.and(finalIndustryConditionBuilder.codeExists(query.industryCodes))
        }
        if (query.contractMethods.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.CONTRACT_METHOD.`in`(query.contractMethods.map { it.name }))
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
            }

    private fun progressCondition(
        query: BidNoticePageQuery,
        state: BidNoticeProgressState,
    ): Condition {
        val cancelled = BID_NOTICES.STATUS.eq(BidNoticeStatus.CANCELLED.name)
        val resultAvailable = activeResultExistsCondition()
        val notCancelledWithoutResult = cancelled.not().and(resultAvailable.not())
        val notStarted = BID_NOTICES.BID_BEGIN_DATE.isNotNull.and(BID_NOTICES.BID_BEGIN_DATE.gt(query.requestedAt))
        val started = BID_NOTICES.BID_BEGIN_DATE.isNull.or(BID_NOTICES.BID_BEGIN_DATE.le(query.requestedAt))
        val accepting = BID_NOTICES.BID_END_DATE.isNull.or(BID_NOTICES.BID_END_DATE.gt(query.requestedAt))

        return when (state) {
            BidNoticeProgressState.CANCELLED -> cancelled
            BidNoticeProgressState.RESULT_AVAILABLE -> cancelled.not().and(resultAvailable)
            BidNoticeProgressState.UPCOMING -> notCancelledWithoutResult.and(notStarted)
            BidNoticeProgressState.OPEN -> notCancelledWithoutResult.and(started).and(accepting)
            BidNoticeProgressState.CLOSED ->
                notCancelledWithoutResult
                    .and(started)
                    .and(BID_NOTICES.BID_END_DATE.isNotNull)
                    .and(BID_NOTICES.BID_END_DATE.le(query.requestedAt))
        }
    }

    private fun activeResultExistsCondition(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_AVAILABLE_BID_NOTICE_STATUSES.map { it.name }))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull),
        )

    private fun regionExistsCondition(regionCodes: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .join(REGIONS)
                .on(REGIONS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID))
                .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                .and(REGIONS.DELETED_AT.isNull)
                .and(REGIONS.CODE.`in`(regionCodes)),
        )

    private fun BidNoticePageQuery.normalizedKeyword(): String? = keyword?.trim()?.takeIf { it.isNotEmpty() }

    private fun LocalDate.startOfDay(): OffsetDateTime = atStartOfDay(clock.zone).toOffsetDateTime()

    private fun LocalDate.nextDayStart(): OffsetDateTime = plusDays(1).atStartOfDay(clock.zone).toOffsetDateTime()
}

internal val RESULT_AVAILABLE_BID_NOTICE_STATUSES =
    setOf(
        BidNoticeResultStatus.OPENED,
        BidNoticeResultStatus.AWARD_PENDING,
        BidNoticeResultStatus.AWARDED,
        BidNoticeResultStatus.UNSUCCESSFUL,
        BidNoticeResultStatus.REBID,
    )

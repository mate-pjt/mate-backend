package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeCommonConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeFinalIndustryConditionBuilder
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeIdMatch
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeSupersededRoundConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRows
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeRegionEligibilityConditionBuilder
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import org.jooq.Condition
import org.jooq.Field
import org.jooq.SortField
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** 전체·곧 마감·결과 목록의 조건과 정렬을 조립한다. */
@Component
class PublicBidNoticeListRowQuerySpecFactory internal constructor(
    private val commonConditionFactory: BidNoticeCommonConditionFactory,
    private val progressConditionFactory: BidNoticeProgressConditionFactory,
    private val regionConditionBuilder: BidNoticeRegionEligibilityConditionBuilder,
    private val industryConditionBuilder: BidNoticeFinalIndustryConditionBuilder,
    private val publicationConditionFactory: BidNoticeUserPublicationConditionFactory,
    private val supersededRoundConditionFactory: BidNoticeSupersededRoundConditionFactory,
) {
    /** 공개가 확정된 분류 행에 목록 종류와 개인 검색 조건을 함께 적용한다. */
    internal fun condition(
        query: PublicBidNoticeListRowPageQuery,
        rows: BidNoticeClassificationRows,
    ): Condition = condition(query, amountCondition(query, rows.baseAmount))

    /** 추정가격은 공고에서 검사하고, 분류별 기초금액 조건만 표시 행이 만들어질 때까지 미룬다. */
    internal fun candidateCondition(query: PublicBidNoticeListRowPageQuery): Condition {
        val price =
            if (filtersBaseAmount(query)) DSL.noCondition() else amountCondition(query, BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT)
        return condition(query, price)
    }

    /** 기초금액 범위가 있으면 분류별로 탈락하는 행이 있어 공고 수를 먼저 제한할 수 없다. */
    internal fun filtersBaseAmount(query: PublicBidNoticeListRowPageQuery): Boolean =
        query.amountType == PersonalBidNoticeAmountType.BASE_PRICE && (query.amountMin != null || query.amountMax != null)

    /** 분류를 펼치지 않고 공고만 고를 때의 조건이다. 기초금액 범위에는 공고의 분류 가운데 하나라도 들면 된다. */
    internal fun noticeCondition(query: PublicBidNoticeListRowPageQuery): Condition =
        condition(query, existingAmountCondition(query, DSL.noCondition()))

    /** 공고 단위 기초금액에 범위 조건이 있을 때만 공사 후보를 금액으로 거른다. */
    internal fun constructionCondition(query: PublicBidNoticeListRowPageQuery): Condition =
        condition(query, existingAmountCondition(query, BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(NOTICE_SCOPE)))

    /** 결과 목록에서 공고와 분류만으로 판단하는 조건이다. 기초금액은 공사면 공고 금액, 물품·용역이면 그 결과의 분류 금액을 본다. */
    internal fun resultNoticeCondition(query: PublicBidNoticeListRowPageQuery): Condition {
        val constructionAmount =
            BID_NOTICES.BID_TYPE
                .eq(BidType.CONSTRUCTION.name)
                .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(NOTICE_SCOPE))
        val classificationAmount =
            BID_NOTICES.BID_TYPE
                .ne(BidType.CONSTRUCTION.name)
                .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(CLASSIFICATION_SCOPE))
                .and(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.eq(BID_NOTICE_RESULTS.BID_CLSFC_NO))
        return condition(query, existingAmountCondition(query, constructionAmount.or(classificationAmount)))
    }

    /** 결과 목록의 검색어가 공고명·기관명·공고번호 중 하나에 들어 있는지 본다. 검색어가 없으면 항상 참이다. */
    internal fun resultNoticeKeywordCondition(query: PublicBidNoticeListRowPageQuery): Condition =
        resultKeyword(query)?.let {
            BID_NOTICES.NOTICE_NAME
                .containsIgnoreCase(it)
                .or(BID_NOTICES.ORDER_AGENCY_NAME.containsIgnoreCase(it))
                .or(BID_NOTICES.DEMAND_AGENCY_NAME.containsIgnoreCase(it))
                .or(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(it))
        } ?: DSL.trueCondition()

    /** 최근 회차를 고른 뒤에만 판단할 수 있는 발표 상태, 개찰일, 낙찰금액, 1순위 업체명 조건이다. */
    internal fun resultCondition(
        query: PublicBidNoticeListRowPageQuery,
        result: PublicBidNoticeResultCandidates,
    ): Condition {
        var condition =
            result.status
                .ne(NOT_PUBLISHED)
                .and(resultDateCondition(query, result.openAt, query.noticeQuery.requestedAt))
        query.successfulBidAmountMin?.let { condition = condition.and(result.successfulBidAmount.ge(BigDecimal.valueOf(it))) }
        query.successfulBidAmountMax?.let { condition = condition.and(result.successfulBidAmount.le(BigDecimal.valueOf(it))) }
        resultKeyword(query)?.let {
            condition = condition.and(DSL.condition(result.noticeKeywordMatched).or(result.firstPlaceName.containsIgnoreCase(it)))
        }
        return condition
    }

    private fun resultKeyword(query: PublicBidNoticeListRowPageQuery): String? =
        query.noticeQuery.keyword
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** 기초금액 범위가 있으면 표시 행에 해당하는 금액이 범위 안에 있는지 확인하고, 없으면 공고의 추정가격만 검사한다. */
    private fun existingAmountCondition(
        query: PublicBidNoticeListRowPageQuery,
        rowAmount: Condition,
    ): Condition {
        val amount = amountCondition(query, BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT)
        if (!filtersBaseAmount(query)) return amount
        return DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_BASE_AMOUNTS)
                .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(rowAmount)
                .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
                .and(amount),
        )
    }

    /** 결과 목록의 검색어는 1순위 업체명까지 함께 봐야 하므로 공고 조건에서 제외한다. */
    private fun condition(
        query: PublicBidNoticeListRowPageQuery,
        amountFilter: Condition,
    ): Condition {
        val noticeQuery = query.noticeQuery
        val keyword = noticeQuery.keyword.takeIf { query.view != BidNoticeListView.RESULT }
        var condition =
            commonConditionFactory
                .condition(keyword, noticeQuery.bidTypes, noticeQuery.contractMethods)
                .and(publicationConditionFactory.existsFor(BID_NOTICES.ID))

        condition =
            when (query.view) {
                BidNoticeListView.RESULT -> condition
                BidNoticeListView.CLOSING_SOON ->
                    condition
                        .and(activeCondition(noticeQuery.requestedAt))
                        .and(supersededRoundConditionFactory.notSuperseded())
                        .and(BID_NOTICES.BID_END_DATE.gt(noticeQuery.requestedAt))
                        .and(BID_NOTICES.BID_END_DATE.le(noticeQuery.requestedAt.plusDays(CLOSING_SOON_DAYS)))
                BidNoticeListView.ALL ->
                    condition
                        .and(
                            if (keyword.isNullOrBlank()) {
                                progressConditionFactory.upcomingOrOpen(noticeQuery.requestedAt)
                            } else {
                                progressConditionFactory.upcomingOpenOrCancelled(noticeQuery.requestedAt)
                            },
                        ).and(supersededRoundConditionFactory.notSuperseded())
                        .and(dateCondition(query, noticeQuery.requestedAt))
            }
        // 결과 목록은 결과가 있는 공고 수만 건을 모두 확인하고, 나머지는 진행 중인 공고만 확인한다.
        val match = if (query.view == BidNoticeListView.RESULT) BidNoticeIdMatch.COLLECTED else BidNoticeIdMatch.PER_NOTICE
        if (noticeQuery.regionCodes.isNotEmpty()) {
            condition =
                condition.and(
                    regionConditionBuilder.eligible(
                        noticeQuery.regionCodes,
                        query.regionOnly,
                        noticeQuery.requestedAt,
                        match,
                    ),
                )
        }
        if (noticeQuery.industryCodes.isNotEmpty()) {
            condition = condition.and(industryConditionBuilder.eligibleFor(noticeQuery.industryCodes, match))
        }
        condition = condition.and(amountFilter)
        condition = condition.and(jointContractCondition(query.jointContract))
        return condition
    }

    /** 같은 공고 안에서는 숫자로 본 분류번호 순으로 정렬한다. */
    internal fun orderFields(
        query: PublicBidNoticeListRowPageQuery,
        rows: BidNoticeClassificationRows,
    ): List<SortField<*>> = noticeOrderFields(query) + BidNoticeClassificationSqlOrder.ascending(rows.bidClsfcNo)

    /** 결과 목록의 페이지를 자를 때와 표시할 때 같은 순서를 쓴다. 최근 개찰 순이고 개찰일이 없으면 마지막에 둔다. */
    internal fun resultOrderFields(
        openAt: Field<OffsetDateTime?>,
        bidNoticeId: Field<*>,
        bidClsfcNo: Field<String?>,
    ): List<SortField<*>> = listOf(openAt.desc().nullsLast(), bidNoticeId.asc()) + BidNoticeClassificationSqlOrder.ascending(bidClsfcNo)

    /** 공사 단독 조회와 분류를 펼치는 조회에 동일한 시각과 동률 정렬을 적용한다. */
    internal fun noticeOrderFields(query: PublicBidNoticeListRowPageQuery): List<SortField<*>> = candidateOrder(query, BID_NOTICES)

    /** 공고 후보와 분류를 펼친 행에 같은 날짜 기준과 동률 순서를 적용한다. */
    internal fun candidateOrder(
        query: PublicBidNoticeListRowPageQuery,
        source: Table<*>,
    ): List<SortField<*>> {
        val id = requireNotNull(source.field(BID_NOTICES.ID))
        return if (query.view == BidNoticeListView.ALL && query.noticeQuery.sort == BidNoticeListSort.NOTICE_PUBLISHED_DESC) {
            listOf(requireNotNull(source.field(BID_NOTICES.NOTICE_PUBLISHED_AT)).desc().nullsLast(), id.desc())
        } else {
            listOf(requireNotNull(source.field(BID_NOTICES.BID_END_DATE)).asc().nullsLast(), id.asc())
        }
    }

    /** 기존 목록의 시작 전·진행 중 판정을 그대로 합쳐 전체 목록을 만든다. */
    private fun activeCondition(requestedAt: OffsetDateTime): Condition =
        progressConditionFactory
            .condition(BidNoticeProgressState.UPCOMING, requestedAt)
            .or(progressConditionFactory.condition(BidNoticeProgressState.OPEN, requestedAt))

    /** 전체 목록에서만 선택한 날짜 종류의 시작일 포함·종료일 포함 조건을 적용한다. */
    private fun dateCondition(
        query: PublicBidNoticeListRowPageQuery,
        requestedAt: OffsetDateTime,
    ): Condition {
        val field =
            when (query.dateType) {
                PersonalBidNoticeDateType.BID_BEGIN -> BID_NOTICES.BID_BEGIN_DATE
                PersonalBidNoticeDateType.PARTICIPATION_DEADLINE -> BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT
                PersonalBidNoticeDateType.BID_CLOSE -> BID_NOTICES.BID_END_DATE
                null -> return DSL.noCondition()
            }
        var condition: Condition = DSL.noCondition()
        query.dateFrom?.let { condition = condition.and(field.ge(it.startOfDay(requestedAt))) }
        query.dateTo?.let { condition = condition.and(field.lt(it.plusDays(1).startOfDay(requestedAt))) }
        return condition
    }

    /** 결과 목록의 기간은 선택 종류 없이 실제 개찰일, 예정 개찰일 순으로 적용한다. */
    private fun resultDateCondition(
        query: PublicBidNoticeListRowPageQuery,
        openAt: Field<OffsetDateTime?>,
        requestedAt: OffsetDateTime,
    ): Condition {
        var condition: Condition = DSL.noCondition()
        query.dateFrom?.let { condition = condition.and(openAt.ge(it.startOfDay(requestedAt))) }
        query.dateTo?.let { condition = condition.and(openAt.lt(it.plusDays(1).startOfDay(requestedAt))) }
        return condition
    }

    /** 기초금액은 현재 분류 행, 추정가격은 공고 값을 사용한다. */
    internal fun amountCondition(
        query: PublicBidNoticeListRowPageQuery,
        rowBaseAmount: Field<BigDecimal?>,
    ): Condition =
        when (query.amountType) {
            // 기초금액은 소수일 수 있어 원 단위 정수 범위를 같은 숫자 타입으로 바꿔 비교한다.
            PersonalBidNoticeAmountType.BASE_PRICE ->
                amountRange(rowBaseAmount, query.amountMin?.let(BigDecimal::valueOf), query.amountMax?.let(BigDecimal::valueOf))
            PersonalBidNoticeAmountType.ESTIMATED_PRICE -> amountRange(BID_NOTICES.ESTIMATED_PRICE, query.amountMin, query.amountMax)
            null -> DSL.noCondition()
        }

    /** 하한·상한 중 주어진 쪽만 포함 경계(이상·이하)로 조건에 더한다. 둘 다 없으면 조건을 걸지 않는다. */
    private fun <T> amountRange(
        field: Field<T>,
        min: T?,
        max: T?,
    ): Condition {
        var condition: Condition = DSL.noCondition()
        min?.let { condition = condition.and(field.ge(it)) }
        max?.let { condition = condition.and(field.le(it)) }
        return condition
    }

    /** 지역의무 공동도급과 그 밖의 공동수급 가능 공고를 서로 겹치지 않게 구분한다. */
    private fun jointContractCondition(jointContract: PersonalBidNoticeJointContract): Condition =
        when (jointContract) {
            PersonalBidNoticeJointContract.ALL -> DSL.noCondition()
            PersonalBidNoticeJointContract.REQUIRED ->
                BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE.eq(REGIONAL_MANDATORY_APPLICABLE)
            PersonalBidNoticeJointContract.AVAILABLE ->
                BID_NOTICES.JOINT_SUPPLY_METHOD_CODE
                    .isNotNull
                    .and(
                        BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE
                            .isNull
                            .or(BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE.ne(REGIONAL_MANDATORY_APPLICABLE)),
                    )
        }

    private fun LocalDate.startOfDay(requestedAt: OffsetDateTime): OffsetDateTime =
        atStartOfDay(KOREA_ZONE).toOffsetDateTime().withOffsetSameInstant(requestedAt.offset)

    private companion object {
        const val CLOSING_SOON_DAYS = 3L
        const val REGIONAL_MANDATORY_APPLICABLE = "APPLICABLE"
        const val NOT_PUBLISHED = "NOT_PUBLISHED"
        const val NOTICE_SCOPE = "NOTICE"
        const val CLASSIFICATION_SCOPE = "CLASSIFICATION"
        val KOREA_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

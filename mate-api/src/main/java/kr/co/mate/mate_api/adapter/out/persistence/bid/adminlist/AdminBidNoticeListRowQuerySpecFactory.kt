package kr.co.mate.mate_api.adapter.out.persistence.bid.adminlist

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeQuerySpecFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeFilterConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRows
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import org.jooq.Condition
import org.jooq.SortField
import org.springframework.stereotype.Component

/** 관리자 표시 행의 공고 공통 condition과 안정적인 기본 order를 조립한다. */
@Component
class AdminBidNoticeListRowQuerySpecFactory internal constructor(
    private val noticeQuerySpecFactory: BidNoticeQuerySpecFactory,
    private val adminFilterFactory: AdminBidNoticeFilterConditionFactory,
) {
    /** 공고 공통 조건과 현재 행 값을 사용하는 관리자 확장 조건을 결합한다. */
    internal fun condition(
        query: AdminBidNoticeListRowPageQuery,
        rows: BidNoticeClassificationRows,
    ): Condition =
        noticeQuerySpecFactory
            .commonCondition(query.noticeQuery)
            .and(adminFilterFactory.conditionForRow(query.adminQuery, query.noticeQuery.requestedAt, rows.baseAmount))

    /** 관리자 주 정렬과 공고 ID 뒤에 숫자 의미의 분류번호 순서를 한 번 적용한다. */
    internal fun orderFields(
        query: AdminBidNoticeListRowPageQuery,
        rows: BidNoticeClassificationRows,
    ): List<SortField<*>> =
        adminFilterFactory.sortFieldsForRow(query.adminQuery, rows.baseAmount) +
            BidNoticeClassificationSqlOrder.ascending(rows.bidClsfcNo)
}

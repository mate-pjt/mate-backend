package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDataQualityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeQuickFilter
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 관리자 BASE_PRICE 필터·정렬을 위한 공고별 active 공식 값 집계를 만든다. */
@Component
class AdminBidNoticeBaseAmountAggregateRelation(
    private val dsl: DSLContext,
) {
    /** BASE_PRICE 집합이 실제로 필요한 관리자 query인지 판정한다. */
    fun isRequired(query: AdminBidNoticeListQuery): Boolean {
        val amountAggregateRequested =
            query.amountType == AdminBidNoticeAmountType.BASE_PRICE &&
                (
                    query.amountMin != null ||
                        query.amountMax != null ||
                        query.amountPresence != null ||
                        query.sort == AdminBidNoticeListSort.AMOUNT_DESC
                )
        return amountAggregateRequested ||
            AdminBidNoticeDataQualityFlag.MISSING_AMOUNT in query.dataQualityFlags ||
            AdminBidNoticeDataQualityFlag.PUBLISHED_BASE_PRICE_MISSING in query.dataQualityFlags ||
            AdminBidNoticeQuickFilter.BASE_AMOUNT_MISSING in query.quickFilters
    }

    /** 공고별 GROUP BY로 cardinality를 bid_notice_id당 최대 한 row로 고정한다. */
    fun create(query: AdminBidNoticeListQuery): AdminBidNoticeBaseAmountAggregate = create(requestedRange(query), null)

    /** 관리자 metadata batch가 같은 공식 값 정의를 page ID 집합에 한정해 사용한다. */
    fun createForBidNoticeIds(bidNoticeIds: Set<Long>): AdminBidNoticeBaseAmountAggregate {
        require(bidNoticeIds.isNotEmpty()) { "관리자 기초금액 summary의 공고 ID 집합은 비어 있을 수 없습니다." }
        return create(DSL.noCondition(), bidNoticeIds)
    }

    private fun create(
        requestedRange: Condition,
        bidNoticeIds: Set<Long>?,
    ): AdminBidNoticeBaseAmountAggregate {
        val canonical = canonicalIdentity()
        var activeRows = BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull.and(BID_NOTICES.DELETED_AT.isNull)
        bidNoticeIds?.let { activeRows = activeRows.and(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(it)) }
        val table =
            dsl
                .select(
                    BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                    DSL.count().`as`(RAW_VALUE_COUNT),
                    DSL.count().filterWhere(canonical).`as`(CANONICAL_VALUE_COUNT),
                    DSL.min(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT).filterWhere(canonical).`as`(MIN_BASE_AMOUNT),
                    DSL.max(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT).filterWhere(canonical).`as`(MAX_BASE_AMOUNT),
                    DSL
                        .count()
                        .filterWhere(canonical.and(requestedRange))
                        .gt(0)
                        .`as`(MATCHES_REQUESTED_RANGE),
                ).from(BID_NOTICE_BASE_AMOUNTS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID))
                .where(activeRows)
                .groupBy(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID)
                .asTable(TABLE_NAME)
        return AdminBidNoticeBaseAmountAggregate.from(table)
    }

    /** scope와 공고 유형이 맞지 않는 active 값을 BASE_PRICE query 전에 명시적으로 거부한다. */
    fun validateCanonicalIdentities(aggregate: AdminBidNoticeBaseAmountAggregate) {
        val mismatchExists =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(aggregate.table)
                    .where(aggregate.rawValueCount.ne(aggregate.canonicalValueCount)),
            )
        if (mismatchExists) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "공고 유형과 기초금액 scope가 일치하지 않습니다.")
        }
    }

    private fun canonicalIdentity(): Condition =
        BID_NOTICES.BID_TYPE
            .eq(BidType.CONSTRUCTION.name)
            .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(NOTICE_SCOPE))
            .and(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.isNull)
            .or(
                BID_NOTICES.BID_TYPE
                    .`in`(BidType.GOODS.name, BidType.SERVICE.name)
                    .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(CLASSIFICATION_SCOPE))
                    .and(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.isNotNull),
            )

    /**
     * min/max가 아니라 각 active 값이 요청 범위에 직접 포함되는지를 집계한다.
     * 요청 범위는 원 단위 정수이고 저장 기초금액은 소수일 수 있어 같은 숫자 타입으로 바꿔 비교한다.
     */
    private fun requestedRange(query: AdminBidNoticeListQuery): Condition {
        var condition: Condition = DSL.noCondition()
        query.amountMin?.let { condition = condition.and(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT.ge(BigDecimal.valueOf(it))) }
        query.amountMax?.let { condition = condition.and(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT.le(BigDecimal.valueOf(it))) }
        return condition
    }

    private companion object {
        const val TABLE_NAME = "admin_base_amount_aggregate"
        const val BID_NOTICE_ID = "bid_notice_id"
        const val RAW_VALUE_COUNT = "raw_value_count"
        const val CANONICAL_VALUE_COUNT = "canonical_value_count"
        const val MIN_BASE_AMOUNT = "min_base_amount"
        const val MAX_BASE_AMOUNT = "max_base_amount"
        const val MATCHES_REQUESTED_RANGE = "matches_requested_range"
        const val NOTICE_SCOPE = "NOTICE"
        const val CLASSIFICATION_SCOPE = "CLASSIFICATION"

        fun AdminBidNoticeBaseAmountAggregate.Companion.from(table: Table<out Record>) =
            AdminBidNoticeBaseAmountAggregate(
                table = table,
                bidNoticeId = requiredField(table, BID_NOTICE_ID, Long::class.java),
                rawValueCount = requiredField(table, RAW_VALUE_COUNT, Int::class.java),
                canonicalValueCount = requiredField(table, CANONICAL_VALUE_COUNT, Int::class.java),
                minBaseAmount = nullableField(table, MIN_BASE_AMOUNT, BigDecimal::class.java),
                maxBaseAmount = nullableField(table, MAX_BASE_AMOUNT, BigDecimal::class.java),
                matchesRequestedRange = requiredField(table, MATCHES_REQUESTED_RANGE, Boolean::class.java),
            )

        fun <T : Any> requiredField(
            table: Table<out Record>,
            name: String,
            type: Class<T>,
        ): Field<T> = table.field(name, type) ?: error("관리자 기초금액 aggregate field가 없습니다. field=$name")

        fun <T : Any> nullableField(
            table: Table<out Record>,
            name: String,
            type: Class<T>,
        ): Field<T?> = table.field(name, type) ?: error("관리자 기초금액 aggregate field가 없습니다. field=$name")
    }
}

/** count와 page query가 공유하는 공고별 aggregate table 및 typed field다. */
data class AdminBidNoticeBaseAmountAggregate(
    val table: Table<out Record>,
    val bidNoticeId: Field<Long>,
    val rawValueCount: Field<Int>,
    val canonicalValueCount: Field<Int>,
    val minBaseAmount: Field<BigDecimal?>,
    val maxBaseAmount: Field<BigDecimal?>,
    val matchesRequestedRange: Field<Boolean>,
) {
    companion object
}

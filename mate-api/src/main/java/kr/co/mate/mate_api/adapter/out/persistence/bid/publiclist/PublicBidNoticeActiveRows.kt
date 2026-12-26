package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.SelectLimitStep
import org.jooq.Table
import org.jooq.impl.DSL
import java.math.BigDecimal

/** 전체 목록과 곧 마감 목록에서 공개·검색 조건을 통과한 공고만 분류별로 펼친다. */
internal class PublicBidNoticeActiveRows(
    private val dsl: DSLContext,
    private val spec: PublicBidNoticeListRowQuerySpecFactory,
    private val query: PublicBidNoticeListRowPageQuery,
) {
    private val filterAmount = spec.filtersBaseAmount(query)
    private val condition = spec.candidateCondition(query)

    /** 기초금액 범위가 없는 전체 건수 계산에서는 분류 키만 세고 금액과 분류 개수는 읽지 않는다. */
    internal fun count(): Long {
        val candidates =
            DSL.name("count_candidates").asMaterialized(
                dsl.select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE).from(BID_NOTICES).where(condition),
            )
        val rows = expand(candidates, includeAmount = filterAmount)
        return dsl
            .with(candidates)
            .selectCount()
            .from(rows)
            .where(if (filterAmount) spec.amountCondition(query, BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT) else DSL.noCondition())
            .fetchOne(0, Long::class.java) ?: 0L
    }

    /** 한 공고의 분류가 페이지 경계를 걸칠 수 있어 앞 페이지까지 포함한 후보를 펼친 뒤 행 단위로 자른다. */
    internal fun page(): PublicBidNoticeActivePage {
        val notice = query.noticeQuery
        val candidates =
            DSL.name("page_candidates").asMaterialized(
                if (filterAmount) {
                    dsl.selectListedNotices(condition)
                } else {
                    dsl.selectSortedNotices(spec, query, condition).limit(notice.offset.toLong() + notice.size)
                },
            )
        val id = requireNotNull(candidates.field(BID_NOTICES.ID))
        val rows = expand(candidates, includeAmount = true)
        val number = requireNotNull(rows.field(NUMBER, String::class.java))
        // 필터에 걸러진 분류까지 포함한 공고의 원래 분류 개수를 보존한다.
        val expanded =
            dsl
                .with(candidates)
                .select(
                    id,
                    requireNotNull(candidates.field(BID_NOTICES.NOTICE_PUBLISHED_AT)),
                    requireNotNull(candidates.field(BID_NOTICES.BID_END_DATE)),
                    number,
                    DSL
                        .count(number)
                        .over()
                        .partitionBy(id)
                        .`as`(KNOWN_COUNT),
                    BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT,
                ).from(rows)
                .asTable("expanded")
        val cls: Field<String?> = requireNotNull(expanded.field(NUMBER, String::class.java))
        val amount = requireNotNull(expanded.field(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT))
        val page =
            dsl
                .selectFrom(expanded)
                .where(if (filterAmount) spec.amountCondition(query, amount) else DSL.noCondition())
                .orderBy(spec.candidateOrder(query, expanded) + BidNoticeClassificationSqlOrder.ascending(cls))
                .limit(notice.size)
                .offset(notice.offset)
                .asTable("display_page")
        return PublicBidNoticeActivePage(
            page,
            requireNotNull(page.field(BID_NOTICES.ID)),
            requireNotNull(page.field(NUMBER, String::class.java)),
            requireNotNull(page.field(KNOWN_COUNT, Int::class.java)),
            requireNotNull(page.field(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT)),
        )
    }

    /** 분류가 없는 공고도 한 행을 남기고, 공사는 공고 금액을 물품·용역은 해당 분류의 금액을 연결한다. */
    private fun expand(
        candidates: Table<*>,
        includeAmount: Boolean,
    ): Table<*> {
        val id = requireNotNull(candidates.field(BID_NOTICES.ID))
        val type = requireNotNull(candidates.field(BID_NOTICES.BID_TYPE))
        val classified = type.`in`(BidType.GOODS.name, BidType.SERVICE.name)
        val keys = classificationKeys(id)
        val classes = DSL.lateral(dsl.selectFrom(keys).where(classified)).`as`("classes")
        val rows = candidates.leftJoin(classes).on(DSL.trueCondition())
        if (!includeAmount) return rows
        val number: Field<String?> = requireNotNull(classes.field(NUMBER, String::class.java))
        val amounts = BID_NOTICE_BASE_AMOUNTS
        val construction =
            type
                .eq(BidType.CONSTRUCTION.name)
                .and(amounts.SCOPE.eq("NOTICE"))
                .and(amounts.BID_CLASSIFICATION_NO.isNull)
        val byClass =
            classified
                .and(amounts.SCOPE.eq("CLASSIFICATION"))
                .and(amounts.BID_CLASSIFICATION_NO.eq(number))
        return rows
            .leftJoin(amounts)
            .on(amounts.BID_NOTICE_ID.eq(id))
            .and(amounts.DELETED_AT.isNull)
            .and(construction.or(byClass))
    }

    /** 세 원천에서 같은 분류가 반복되거나 개찰 회차가 여러 개여도 분류번호만 합집합에 넣어 한 번만 센다. */
    private fun classificationKeys(id: Field<Long?>): Table<*> {
        val amounts = BID_NOTICE_BASE_AMOUNTS
        val items = BID_NOTICE_PURCHASE_ITEMS
        val results = BID_NOTICE_RESULTS
        return dsl
            .select(amounts.BID_CLASSIFICATION_NO.`as`(NUMBER))
            .from(amounts)
            .where(amounts.BID_NOTICE_ID.eq(id))
            .and(amounts.SCOPE.eq("CLASSIFICATION"))
            .and(amounts.DELETED_AT.isNull)
            .union(
                dsl
                    .select(items.BID_CLSFC_NO)
                    .from(items)
                    .where(items.BID_NOTICE_ID.eq(id))
                    .and(items.DELETED_AT.isNull),
            ).union(
                dsl
                    .select(results.BID_CLSFC_NO)
                    .from(results)
                    .where(results.BID_NOTICE_ID.eq(id))
                    .and(results.DELETED_AT.isNull),
            ).asTable("classification_keys")
    }

    private companion object {
        const val NUMBER = "classification_number"
        const val KNOWN_COUNT = "known_classification_count"
    }
}

/** 확정된 페이지에 공고 본문을 연결할 때 쓰는 분류와 금액 필드다. */
internal data class PublicBidNoticeActivePage(
    val table: Table<*>,
    val id: Field<Long?>,
    val number: Field<String?>,
    val knownCount: Field<Int>,
    val amount: Field<BigDecimal?>,
)

private fun DSLContext.selectListedNotices(condition: Condition) =
    select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE, BID_NOTICES.NOTICE_PUBLISHED_AT, BID_NOTICES.BID_END_DATE)
        .from(BID_NOTICES)
        .where(condition)

/**
 * 조건에 맞는 공고를 목록 순서로 세운다. 부르는 쪽에서 페이지만큼 자른다.
 *
 * 전체 목록을 마감순으로 세우면 마감일 인덱스의 앞쪽은 모두 이미 마감한 공고다. 조건과 정렬을 한 번에 쓰면 PostgreSQL이 그 인덱스를 따라
 * 지난 공고를 모두 읽으므로, 조건에 맞는 공고를 먼저 확정한 뒤 정렬한다.
 */
internal fun DSLContext.selectSortedNotices(
    spec: PublicBidNoticeListRowQuerySpecFactory,
    query: PublicBidNoticeListRowPageQuery,
    condition: Condition,
): SelectLimitStep<out Record> {
    val notices = selectListedNotices(condition)
    val startsFromClosedNotices =
        query.view == BidNoticeListView.ALL && query.noticeQuery.sort != BidNoticeListSort.NOTICE_PUBLISHED_DESC
    if (!startsFromClosedNotices) return notices.orderBy(spec.noticeOrderFields(query))
    val matched = DSL.name("matched_notices").asMaterialized(notices)
    return with(matched).selectFrom(matched).orderBy(spec.candidateOrder(query, matched))
}

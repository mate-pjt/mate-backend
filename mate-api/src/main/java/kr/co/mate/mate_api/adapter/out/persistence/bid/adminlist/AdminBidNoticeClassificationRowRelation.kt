package kr.co.mate.mate_api.adapter.out.persistence.bid.adminlist

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_CLSFC_NO
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_NOTICE_ID
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.OBSERVED_AT
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** Active 공고와 canonical 분류 관찰을 관리자 목록의 표시 행 relation으로 펼친다. */
@Component
class AdminBidNoticeClassificationRowRelation internal constructor(
    private val dsl: DSLContext,
    private val observationRelation: BidNoticeClassificationObservationRelation,
) {
    /** 0분류 singleton과 실제 분류 행을 같은 typed derived table로 만든다. */
    internal fun create(): AdminBidNoticeClassificationRows {
        val catalog = classificationCatalog()
        val catalogNoticeId = requiredField(catalog, BID_NOTICE_ID, Long::class.java)
        val catalogBidClsfcNo = nullableField(catalog, BID_CLSFC_NO, String::class.java)
        val catalogObservedAt = nullableField(catalog, OBSERVED_AT, OffsetDateTime::class.java)
        val baseAmount = BID_NOTICE_BASE_AMOUNTS.`as`("admin_list_row_base_amount")
        val knownClassificationCount = DSL.count(catalogBidClsfcNo).over().partitionBy(BID_NOTICES.ID)
        val table =
            dsl
                .select(
                    BID_NOTICES.ID.`as`(BID_NOTICE_ID),
                    catalogBidClsfcNo.`as`(BID_CLSFC_NO),
                    catalogObservedAt.`as`(OBSERVED_AT),
                    knownClassificationCount.`as`(KNOWN_CLASSIFICATION_COUNT),
                    baseAmount.BASE_AMOUNT.`as`(BASE_AMOUNT),
                ).from(BID_NOTICES)
                .leftJoin(catalog)
                .on(catalogNoticeId.eq(BID_NOTICES.ID))
                .leftJoin(baseAmount)
                .on(baseAmountJoinCondition(baseAmount, catalogBidClsfcNo))
                .where(BID_NOTICES.DELETED_AT.isNull)
                .asTable(TABLE_NAME)
        return AdminBidNoticeClassificationRows(
            table = table,
            bidNoticeId = requiredField(table, BID_NOTICE_ID, Long::class.java),
            bidClsfcNo = nullableField(table, BID_CLSFC_NO, String::class.java),
            observedAt = nullableField(table, OBSERVED_AT, OffsetDateTime::class.java),
            knownClassificationCount = requiredField(table, KNOWN_CLASSIFICATION_COUNT, Int::class.java),
            baseAmount = nullableField(table, BASE_AMOUNT, Long::class.java),
        )
    }

    /** 기존 observation 합집합을 분류 identity별 최초 관찰시각으로 접는다. */
    private fun classificationCatalog(): Table<out Record> {
        val observations = observationRelation.table()
        val bidNoticeId = requiredField(observations, BID_NOTICE_ID, Long::class.java)
        val bidClsfcNo = nullableField(observations, BID_CLSFC_NO, String::class.java)
        val observedAt = nullableField(observations, OBSERVED_AT, OffsetDateTime::class.java)
        return dsl
            .select(
                bidNoticeId.`as`(BID_NOTICE_ID),
                bidClsfcNo.`as`(BID_CLSFC_NO),
                DSL.min(observedAt).`as`(OBSERVED_AT),
            ).from(observations)
            .groupBy(bidNoticeId, bidClsfcNo)
            .asTable(CATALOG_TABLE_NAME)
    }

    /** 공사는 NOTICE 값을, 물품·용역은 현재 분류 identity의 CLASSIFICATION 값을 연결한다. */
    private fun baseAmountJoinCondition(
        baseAmount: kr.co.mate.mate_api.generated.jooq.tables.BidNoticeBaseAmounts,
        bidClsfcNo: Field<String?>,
    ) = baseAmount.BID_NOTICE_ID
        .eq(BID_NOTICES.ID)
        .and(baseAmount.DELETED_AT.isNull)
        .and(
            BID_NOTICES.BID_TYPE
                .eq(BidType.CONSTRUCTION.name)
                .and(baseAmount.SCOPE.eq(NOTICE_SCOPE))
                .and(baseAmount.BID_CLASSIFICATION_NO.isNull)
                .or(
                    BID_NOTICES.BID_TYPE
                        .`in`(BidType.GOODS.name, BidType.SERVICE.name)
                        .and(baseAmount.SCOPE.eq(CLASSIFICATION_SCOPE))
                        .and(baseAmount.BID_CLASSIFICATION_NO.eq(bidClsfcNo)),
                ),
        )

    private fun <T : Any> requiredField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T> = requireNotNull(table.field(name, type)) { "관리자 표시 행 relation field가 없습니다. field=$name" }

    private fun <T : Any> nullableField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T?> = requireNotNull(table.field(name, type)) { "관리자 표시 행 relation field가 없습니다. field=$name" }

    private companion object {
        const val TABLE_NAME = "admin_bid_notice_classification_rows"
        const val CATALOG_TABLE_NAME = "admin_bid_notice_classification_catalog"
        const val KNOWN_CLASSIFICATION_COUNT = "known_classification_count"
        const val BASE_AMOUNT = "base_amount"
        const val NOTICE_SCOPE = "NOTICE"
        const val CLASSIFICATION_SCOPE = "CLASSIFICATION"
    }
}

/** 관리자 count/page query가 공유하는 표시 행 table과 typed field다. */
internal data class AdminBidNoticeClassificationRows(
    val table: Table<out Record>,
    val bidNoticeId: Field<Long>,
    val bidClsfcNo: Field<String?>,
    val observedAt: Field<OffsetDateTime?>,
    val knownClassificationCount: Field<Int>,
    val baseAmount: Field<Long?>,
)

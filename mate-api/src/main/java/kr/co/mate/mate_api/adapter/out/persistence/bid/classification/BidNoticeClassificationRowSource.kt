package kr.co.mate.mate_api.adapter.out.persistence.bid.classification

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_CLSFC_NO
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_NOTICE_ID
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.OBSERVED_AT
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.BidNoticeBaseAmounts
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 공고의 확인된 분류를 목록에서 사용할 한 행씩 펼친다. */
@Component
class BidNoticeClassificationRowSource internal constructor(
    private val dsl: DSLContext,
    private val observationSource: BidNoticeClassificationObservationRelation,
) {
    /** 공사는 한 행, 물품·용역은 확인된 분류 수만큼 행을 만든다. */
    internal fun create(): BidNoticeClassificationRows = createRows(null)

    /** 지정한 공고만 세 수집 원천의 집계 이전에 제한한다. 빈 집합을 전체 조회로 해석하지 않는다. */
    internal fun create(bidNoticeIds: Set<Long>): BidNoticeClassificationRows {
        require(bidNoticeIds.isNotEmpty() && bidNoticeIds.all { it > 0 }) { "분류 행 조회에는 양수 공고 ID가 필요합니다." }
        return createRows(bidNoticeIds)
    }

    /** null은 기존 전체 목록 경로다. 제한 경로도 같은 분류·금액·개수 규칙을 쓰되 본문과 관찰 원천을 함께 좁힌다. */
    private fun createRows(bidNoticeIds: Set<Long>?): BidNoticeClassificationRows {
        val catalog = mergedClassifications(bidNoticeIds)
        val catalogNoticeId = requiredField(catalog, BID_NOTICE_ID, Long::class.java)
        val catalogBidClsfcNo = nullableField(catalog, BID_CLSFC_NO, String::class.java)
        val catalogObservedAt = nullableField(catalog, OBSERVED_AT, OffsetDateTime::class.java)
        val baseAmount = BID_NOTICE_BASE_AMOUNTS.`as`("list_row_base_amount")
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
                .on(
                    catalogNoticeId
                        .eq(BID_NOTICES.ID)
                        .and(BID_NOTICES.BID_TYPE.`in`(BidType.GOODS.name, BidType.SERVICE.name)),
                ).leftJoin(baseAmount)
                .on(baseAmountJoinCondition(baseAmount, catalogBidClsfcNo))
                .where(BID_NOTICES.DELETED_AT.isNull)
                .and(bidNoticeIds?.let(BID_NOTICES.ID::`in`) ?: DSL.noCondition())
                .asTable(TABLE_NAME)
        return BidNoticeClassificationRows(
            table = table,
            bidNoticeId = requiredField(table, BID_NOTICE_ID, Long::class.java),
            bidClsfcNo = nullableField(table, BID_CLSFC_NO, String::class.java),
            observedAt = nullableField(table, OBSERVED_AT, OffsetDateTime::class.java),
            knownClassificationCount = requiredField(table, KNOWN_CLASSIFICATION_COUNT, Int::class.java),
            baseAmount = nullableField(table, BASE_AMOUNT, BigDecimal::class.java),
        )
    }

    /** 세 수집 결과에 반복된 같은 분류를 하나로 합치고 최초 확인 시각을 남긴다. */
    private fun mergedClassifications(bidNoticeIds: Set<Long>?): Table<out Record> {
        val observations = bidNoticeIds?.let(observationSource::table) ?: observationSource.table()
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

    /** 공사는 공고 기초금액을, 물품·용역은 현재 분류의 기초금액을 연결한다. */
    private fun baseAmountJoinCondition(
        baseAmount: BidNoticeBaseAmounts,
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
    ): Field<T> = requireNotNull(table.field(name, type)) { "분류 행 조회 필드가 없습니다. field=$name" }

    private fun <T : Any> nullableField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T?> = requireNotNull(table.field(name, type)) { "분류 행 조회 필드가 없습니다. field=$name" }

    private companion object {
        const val TABLE_NAME = "bid_notice_classification_rows"
        const val CATALOG_TABLE_NAME = "bid_notice_classification_catalog"
        const val KNOWN_CLASSIFICATION_COUNT = "known_classification_count"
        const val BASE_AMOUNT = "base_amount"
        const val NOTICE_SCOPE = "NOTICE"
        const val CLASSIFICATION_SCOPE = "CLASSIFICATION"
    }
}

/** 목록 count와 page 조회가 함께 쓰는 분류 행 table과 필드다. */
internal data class BidNoticeClassificationRows(
    val table: Table<out Record>,
    val bidNoticeId: Field<Long>,
    val bidClsfcNo: Field<String?>,
    val observedAt: Field<OffsetDateTime?>,
    val knownClassificationCount: Field<Int>,
    val baseAmount: Field<BigDecimal?>,
)

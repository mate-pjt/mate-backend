package kr.co.mate.mate_api.adapter.out.persistence.bid.classification

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 단건 catalog와 관리자 batch summary가 공유하는 물품·용역 active 분류 관찰 합집합을 만든다. */
@Component
internal class BidNoticeClassificationObservationRelation(
    private val dsl: DSLContext,
) {
    /**
     * 모든 활성 물품·용역 공고의 분류 관찰을 기존 전체 목록에 제공한다.
     * @return 세 수집 원천의 분류 조회식. 확인된 분류가 없으면 실행 결과는 빈 행 집합이다.
     */
    fun table(): Table<out Record> = createTable(null)

    /**
     * 지정한 공고들의 활성 기초금액·구매품목·분류별 최신 결과 관찰을 결합한다.
     * @param bidNoticeIds 집계 전에 범위를 제한할 비어 있지 않은 공고 ID 집합
     * @return 지정 범위의 분류 조회식. 활성 물품·용역 또는 확인된 분류가 없으면 실행 결과는 빈 행 집합이다.
     * @throws IllegalArgumentException 빈 ID 집합은 전체 조회로 간주하지 않고 거부한다.
     */
    fun table(bidNoticeIds: Set<Long>): Table<out Record> {
        require(bidNoticeIds.isNotEmpty()) { "분류 관찰 relation의 공고 ID 집합은 비어 있을 수 없습니다." }
        return createTable(bidNoticeIds)
    }

    /** 세 projection의 합집합 정의를 한 곳에 두고 필요할 때만 공고 ID 범위를 제한한다. */
    private fun createTable(bidNoticeIds: Set<Long>?): Table<out Record> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.`as`(BID_CLSFC_NO),
                BID_NOTICE_BASE_AMOUNTS.CREATED_AT.`as`(OBSERVED_AT),
            ).from(BID_NOTICE_BASE_AMOUNTS)
            .where(bidNoticeIds?.let(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID::`in`) ?: DSL.noCondition())
            .and(activeClassificationNotice(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID, bidNoticeIds))
            .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(CLASSIFICATION_SCOPE))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
            .unionAll(
                dsl
                    .select(
                        BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                        BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO.`as`(BID_CLSFC_NO),
                        BID_NOTICE_PURCHASE_ITEMS.CREATED_AT.`as`(OBSERVED_AT),
                    ).from(BID_NOTICE_PURCHASE_ITEMS)
                    .where(bidNoticeIds?.let(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID::`in`) ?: DSL.noCondition())
                    .and(activeClassificationNotice(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID, bidNoticeIds))
                    .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull),
            ).unionAll(latestResultObservations(bidNoticeIds))
            .asTable("bid_notice_classification_observations")

    /** 최신 회차로 분류당 한 row를 고르되 observedAt은 같은 분류의 전체 active 이력 중 최초 시각을 보존한다. */
    private fun latestResultObservations(bidNoticeIds: Set<Long>?) =
        dsl
            .select(
                BID_NOTICE_RESULTS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                BID_NOTICE_RESULTS.BID_CLSFC_NO.`as`(BID_CLSFC_NO),
                DSL
                    .min(BID_NOTICE_RESULTS.CREATED_AT)
                    .over()
                    .partitionBy(BID_NOTICE_RESULTS.BID_NOTICE_ID, BID_NOTICE_RESULTS.BID_CLSFC_NO)
                    .`as`(OBSERVED_AT),
            ).distinctOn(BID_NOTICE_RESULTS.BID_NOTICE_ID, BID_NOTICE_RESULTS.BID_CLSFC_NO)
            .from(BID_NOTICE_RESULTS)
            .where(bidNoticeIds?.let(BID_NOTICE_RESULTS.BID_NOTICE_ID::`in`) ?: DSL.noCondition())
            .and(activeClassificationNotice(BID_NOTICE_RESULTS.BID_NOTICE_ID, bidNoticeIds))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_RESULTS.BID_NOTICE_ID,
                BID_NOTICE_RESULTS.BID_CLSFC_NO,
                BID_NOTICE_RESULTS.RBID_NO.desc(),
                BID_NOTICE_RESULTS.ID.desc(),
            )

    /** 세 수집 원천의 활성 물품·용역 확인에도 같은 ID 범위를 전달해, 제한 조회가 전체 공고와 결합되지 않게 한다. null은 기존 전체 경로다. */
    private fun activeClassificationNotice(
        sourceBidNoticeId: Field<Long?>,
        bidNoticeIds: Set<Long>?,
    ): Condition {
        val activeNotice = BID_NOTICES.`as`("active_classification_notice")
        return DSL.exists(
            dsl
                .selectOne()
                .from(activeNotice)
                .where(activeNotice.ID.eq(sourceBidNoticeId))
                .and(bidNoticeIds?.let(activeNotice.ID::`in`) ?: DSL.noCondition())
                .and(activeNotice.BID_TYPE.`in`(BidType.GOODS.name, BidType.SERVICE.name))
                .and(activeNotice.DELETED_AT.isNull),
        )
    }

    companion object {
        const val BID_NOTICE_ID = "bid_notice_id"
        const val BID_CLSFC_NO = "bid_clsfc_no"
        const val OBSERVED_AT = "observed_at"
        private const val CLASSIFICATION_SCOPE = "CLASSIFICATION"
    }
}

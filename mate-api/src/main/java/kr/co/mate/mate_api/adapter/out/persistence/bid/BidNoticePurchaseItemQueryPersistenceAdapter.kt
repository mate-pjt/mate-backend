package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSectionResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 공고별 현재 구매품목 상태, 요약과 활성 목록을 조회한다. */
@Repository
class BidNoticePurchaseItemQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticePurchaseItemQueryPort {
    override fun find(query: BidNoticePurchaseItemQuery): BidNoticePurchaseItemSectionResult? {
        val notice =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(query.bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .fetchOne() ?: return null
        val businessType = enumValue<BidType>(notice[BID_NOTICES.BID_TYPE], "공고 업무 유형")
        if (businessType == BidType.CONSTRUCTION) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "공사 공고는 구매품목 section을 지원하지 않습니다.",
            )
        }
        val state =
            dsl
                .selectFrom(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
                .where(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID.eq(query.bidNoticeId))
                .fetchOne()
        if (state == null) {
            return BidNoticePurchaseItemSectionResult(
                bidNoticeId = query.bidNoticeId,
                businessType = businessType,
                status = BidNoticeEnrichmentStatus.UNKNOWN,
                sourceVersionAt = null,
                lastSuccessfulCollectedAt = null,
                summary = BidNoticePurchaseItemSectionResult.Summary(0, null, null, null, null),
                items = emptyList(),
                page = query.page,
                size = query.size,
                totalElements = 0,
            )
        }
        val total =
            dsl
                .fetchCount(
                    BID_NOTICE_PURCHASE_ITEMS,
                    BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.eq(query.bidNoticeId).and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull),
                ).toLong()
        val count = DSL.count()
        val quantityCount = DSL.count(BID_NOTICE_PURCHASE_ITEMS.QUANTITY)
        val unitPriceCount = DSL.count(BID_NOTICE_PURCHASE_ITEMS.UNIT_PRICE)
        val sumQuantity = DSL.sum(BID_NOTICE_PURCHASE_ITEMS.QUANTITY)
        val sumAmount =
            DSL.sum(
                BID_NOTICE_PURCHASE_ITEMS.QUANTITY.mul(BID_NOTICE_PURCHASE_ITEMS.UNIT_PRICE),
            )
        val minPrice = DSL.min(BID_NOTICE_PURCHASE_ITEMS.UNIT_PRICE)
        val maxPrice = DSL.max(BID_NOTICE_PURCHASE_ITEMS.UNIT_PRICE)
        val aggregate =
            dsl
                .select(count, quantityCount, unitPriceCount, sumQuantity, sumAmount, minPrice, maxPrice)
                .from(BID_NOTICE_PURCHASE_ITEMS)
                .where(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.eq(query.bidNoticeId))
                .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)
                .fetchOne()!!
        val allQuantity = total > 0 && aggregate[quantityCount].toLong() == total
        val allPrice = total > 0 && aggregate[unitPriceCount].toLong() == total
        val items =
            dsl
                .selectFrom(BID_NOTICE_PURCHASE_ITEMS)
                .where(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.eq(query.bidNoticeId))
                .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)
                .orderBy(
                    BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO,
                    BID_NOTICE_PURCHASE_ITEMS.PRODUCT_SEQUENCE_NO,
                    BID_NOTICE_PURCHASE_ITEMS.ID,
                ).limit(query.size)
                .offset(query.offset)
                .fetch { row ->
                    BidNoticePurchaseItemSectionResult.Item(
                        required(row.bidClsfcNo, "품목 분류번호가 없습니다."),
                        required(row.productSequenceNo, "품목 순번이 없습니다."),
                        row.itemClassificationNo,
                        row.itemClassificationName,
                        row.detailedItemNo,
                        row.detailedItemName,
                        row.specification,
                        row.quantity,
                        row.unit,
                        row.unitPrice,
                        row.deliveryDeadline,
                        row.deliveryDays,
                        row.deliveryPlace,
                        row.deliveryCondition,
                    )
                }
        return BidNoticePurchaseItemSectionResult(
            query.bidNoticeId,
            businessType,
            enumValue<BidNoticeEnrichmentStatus>(state.status, "구매품목 section 상태"),
            state.appliedSourceVersionAt,
            state.lastSuccessfulCollectedAt,
            BidNoticePurchaseItemSectionResult.Summary(
                total,
                aggregate[sumQuantity]?.takeIf { allQuantity },
                aggregate[sumAmount]?.takeIf { allQuantity && allPrice },
                aggregate[minPrice]?.takeIf { allPrice },
                aggregate[maxPrice]?.takeIf { allPrice },
            ),
            items,
            query.page,
            query.size,
            total,
        )
    }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

package kr.co.mate.mate_api.adapter.out.persistence.bid.relatednotice

import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceMatchFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceStateReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** source 공고의 lifecycle과 현재 공식 업종·구매품목 projection을 읽는 jOOQ adapter다. */
@Repository
internal class RelatedBidNoticeSourceFactsPersistenceAdapter(
    private val dsl: DSLContext,
) : RelatedBidNoticeSourceFactsPort {
    /** soft-delete 조건을 걸지 않아 저장된 공고와 실제 missing을 구분한다. */
    override fun findState(bidNoticeId: Long): RelatedBidNoticeSourceStateReadModel? =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.STATUS,
                BID_NOTICES.BID_END_DATE,
                BID_NOTICES.DELETED_AT,
            ).from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .fetchOne { row ->
                RelatedBidNoticeSourceStateReadModel(
                    bidNoticeId = required(row[BID_NOTICES.ID], "관련 source 공고 ID가 없습니다."),
                    bidType = enumValue(required(row[BID_NOTICES.BID_TYPE], "관련 source 업무 유형이 없습니다."), "업무 유형"),
                    status = enumValue(required(row[BID_NOTICES.STATUS], "관련 source 상태가 없습니다."), "공고 상태"),
                    bidEndAt = row[BID_NOTICES.BID_END_DATE],
                    deletedAt = row[BID_NOTICES.DELETED_AT],
                )
            }

    /** 최종 publication의 nonblank code와 선택 분류 범위의 활성 구매품목만 source 사실로 반환한다. */
    override fun findMatchFacts(query: RelatedBidNoticeSourceFactsQuery): RelatedBidNoticeSourceMatchFactsReadModel =
        RelatedBidNoticeSourceMatchFactsReadModel(
            industryCodes = findFinalIndustryCodes(query.bidNoticeId),
            purchaseItems = findPurchaseItems(query),
        )

    /** 직접·대체 허용·수집 당시 포함 관계가 이미 병합된 current publication code를 그대로 읽는다. */
    private fun findFinalIndustryCodes(bidNoticeId: Long): Set<String> =
        dsl
            .selectDistinct(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE)
            .from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
            .join(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
            .on(
                BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID),
            ).where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq("HAS_ROWS"))
            .and(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE.isNotNull)
            .and(DSL.trim(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE).ne(""))
            .fetch(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE)
            .filterNotNull()
            .toSet()

    /** 공사는 구매품목을 읽지 않고 물품·용역은 선택 분류 또는 전체 active item scope를 읽는다. */
    private fun findPurchaseItems(query: RelatedBidNoticeSourceFactsQuery): List<RelatedBidNoticeSourceMatchFactsReadModel.PurchaseItem> {
        if (query.bidType == BidType.CONSTRUCTION) return emptyList()

        return dsl
            .select(
                BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NO,
                BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NO,
            ).from(BID_NOTICE_PURCHASE_ITEMS)
            .where(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.eq(query.bidNoticeId))
            .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)
            .and(
                query.selectedBidClsfcNo?.let(BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO::eq)
                    ?: DSL.noCondition(),
            ).fetch { row ->
                RelatedBidNoticeSourceMatchFactsReadModel.PurchaseItem(
                    detailedItemNo = row[BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NO],
                    itemClassificationNo = row[BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NO],
                )
            }
    }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String,
        label: String,
    ): T =
        enumValues<T>().firstOrNull { it.name == value }
            ?: persistenceError("관련 source $label 값이 올바르지 않습니다. value=$value")

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

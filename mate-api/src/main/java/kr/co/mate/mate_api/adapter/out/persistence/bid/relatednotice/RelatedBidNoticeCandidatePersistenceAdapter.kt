package kr.co.mate.mate_api.adapter.out.persistence.bid.relatednotice

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCurrentPublicationReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.toParticipationRegionDisplayName
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQueryPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateSliceReadModel
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeMatchCriterion
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** exact-match relation을 활성 target 공고 카드의 count 없는 Slice로 조회하는 jOOQ adapter다. */
@Repository
internal class RelatedBidNoticeCandidatePersistenceAdapter(
    private val dsl: DSLContext,
    private val classificationObservationRelation: BidNoticeClassificationObservationRelation,
    private val participationRegionPublicationReader: BidNoticeParticipationRegionCurrentPublicationReader,
) : RelatedBidNoticeCandidateQueryPort {
    /** identifier로 후보를 먼저 제한하고 target dedupe·정렬·size+1을 한 DB query에서 적용한다. */
    override fun findSlice(query: RelatedBidNoticeCandidateQuery): RelatedBidNoticeCandidateSliceReadModel {
        require(query.criterion.values.isNotEmpty()) { "관련 공고 exact-match 값은 비어 있을 수 없습니다." }
        val matches = createMatchRelation(query.criterion)
        val rows =
            dsl
                .select(
                    BID_NOTICES.ID,
                    matches.bidClsfcNo,
                    BID_NOTICES.NOTICE_NAME,
                    BID_NOTICES.BID_TYPE,
                    BID_NOTICES.NOTICE_PUBLISHED_AT,
                    BID_NOTICES.ESTIMATED_PRICE,
                    BID_NOTICES.VAT_AMOUNT,
                ).from(matches.table)
                .join(BID_NOTICES)
                .on(matches.bidNoticeId.eq(BID_NOTICES.ID))
                .where(BID_NOTICES.ID.ne(query.sourceBidNoticeId))
                .and(BID_NOTICES.BID_TYPE.eq(query.bidType.name))
                .and(activeTargetCondition(query.requestedAt))
                .orderBy(
                    BID_NOTICES.NOTICE_PUBLISHED_AT.desc().nullsLast(),
                    BID_NOTICES.ID.desc(),
                ).limit(query.size + 1)
                .offset(query.offset)
                .fetch { row ->
                    val bidNoticeId = required(row[BID_NOTICES.ID], "관련 target 공고 ID가 없습니다.")
                    val bidClsfcNo =
                        validatedTargetBidClsfcNo(
                            criterion = query.criterion,
                            bidNoticeId = bidNoticeId,
                            bidClsfcNo = row[matches.bidClsfcNo],
                        )
                    CandidateRow(
                        bidNoticeId = bidNoticeId,
                        bidClsfcNo = bidClsfcNo,
                        noticeName = required(row[BID_NOTICES.NOTICE_NAME], "관련 target 공고명이 없습니다."),
                        bidType = enumValue(required(row[BID_NOTICES.BID_TYPE], "관련 target 업무 유형이 없습니다.")),
                        noticePublishedAt = row[BID_NOTICES.NOTICE_PUBLISHED_AT],
                        estimatedPrice = row[BID_NOTICES.ESTIMATED_PRICE],
                        vatAmount = row[BID_NOTICES.VAT_AMOUNT],
                    )
                }
        val bidNoticeIds = rows.map(CandidateRow::bidNoticeId).toSet()
        val classificationCounts = findClassificationCounts(bidNoticeIds)
        val participationRegions = participationRegionPublicationReader.findByBidNoticeIds(bidNoticeIds)
        val items =
            rows.map { row ->
                val knownClassificationCount = classificationCounts[row.bidNoticeId] ?: 0
                if (query.criterion !is RelatedBidNoticeMatchCriterion.Industry && knownClassificationCount < 1) {
                    persistenceError("품목 일치 target의 알려진 분류가 없습니다. bidNoticeId=${row.bidNoticeId}")
                }
                RelatedBidNoticeCandidateSliceReadModel.Item(
                    bidNoticeId = row.bidNoticeId,
                    bidClsfcNo = row.bidClsfcNo,
                    knownClassificationCount = knownClassificationCount,
                    noticeName = row.noticeName,
                    bidType = row.bidType,
                    participationRegionDisplayName =
                        participationRegions[row.bidNoticeId].toParticipationRegionDisplayName(),
                    noticePublishedAt = row.noticePublishedAt,
                    estimatedPrice = row.estimatedPrice,
                    vatAmount = row.vatAmount,
                )
            }
        val hasNext = rows.size > query.size
        return RelatedBidNoticeCandidateSliceReadModel(
            items = if (hasNext) items.take(query.size) else items,
            hasNext = hasNext,
        )
    }

    /** 업종은 notice-wide null identity로, 품목은 실제 matching row의 canonical 첫 분류로 target을 한 번만 만든다. */
    private fun createMatchRelation(criterion: RelatedBidNoticeMatchCriterion): MatchRelation {
        val table =
            when (criterion) {
                is RelatedBidNoticeMatchCriterion.Industry ->
                    dsl
                        .select(
                            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.`as`(MATCH_NOTICE_ID),
                            DSL.castNull(String::class.java).`as`(MATCH_BID_CLSFC_NO),
                        ).from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                        .join(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
                        .on(
                            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID
                                .eq(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID),
                        ).where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq("HAS_ROWS"))
                        .and(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE.`in`(criterion.values))
                        .groupBy(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID)
                        .asTable(MATCH_TABLE)
                is RelatedBidNoticeMatchCriterion.DetailedItem ->
                    createItemMatchRelation(BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NO, criterion.values)
                is RelatedBidNoticeMatchCriterion.ItemClassification ->
                    createItemMatchRelation(BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NO, criterion.values)
            }
        return MatchRelation(
            table = table,
            bidNoticeId = requiredField(table, MATCH_NOTICE_ID, Long::class.java),
            bidClsfcNo = nullableField(table, MATCH_BID_CLSFC_NO, String::class.java),
        )
    }

    /** 한 target의 matching item이 여러 개여도 실제 일치 row 중 canonical 분류 하나만 남긴다. */
    private fun createItemMatchRelation(
        identifier: Field<String?>,
        values: Set<String>,
    ): Table<out Record> =
        dsl
            .select(
                BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.`as`(MATCH_NOTICE_ID),
                BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO.`as`(MATCH_BID_CLSFC_NO),
            ).distinctOn(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID)
            .from(BID_NOTICE_PURCHASE_ITEMS)
            .where(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)
            .and(identifier.`in`(values))
            .orderBy(
                listOf(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.asc()) +
                    BidNoticeClassificationSqlOrder.ascending(BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO),
            ).asTable(MATCH_TABLE)

    /** size+1로 먼저 제한된 target들만 기존 active classification observation에서 batch 집계한다. */
    private fun findClassificationCounts(bidNoticeIds: Set<Long>): Map<Long, Int> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val observations = classificationObservationRelation.table(bidNoticeIds)
        val observedNoticeId = requiredField(observations, BidNoticeClassificationObservationRelation.BID_NOTICE_ID, Long::class.java)
        val observedBidClsfcNo = nullableField(observations, BidNoticeClassificationObservationRelation.BID_CLSFC_NO, String::class.java)
        return dsl
            .select(observedNoticeId, observedBidClsfcNo)
            .from(observations)
            .groupBy(observedNoticeId, observedBidClsfcNo)
            .fetch { row ->
                val bidNoticeId = required(row[observedNoticeId], "관련 target 분류 관찰의 공고 ID가 없습니다.")
                val bidClsfcNo = required(row[observedBidClsfcNo], "관련 target 분류 관찰의 분류번호가 없습니다.")
                if (!BidNoticeClassificationIdentityPolicy.isCanonical(bidClsfcNo)) {
                    persistenceError("관련 target catalog 분류번호가 canonical 형식이 아닙니다. bidNoticeId=$bidNoticeId, bidClsfcNo=$bidClsfcNo")
                }
                bidNoticeId
            }.groupingBy { it }
            .eachCount()
    }

    /** 업종은 notice-wide null, 품목은 실제 matching canonical 분류라는 port identity 계약을 고정한다. */
    private fun validatedTargetBidClsfcNo(
        criterion: RelatedBidNoticeMatchCriterion,
        bidNoticeId: Long,
        bidClsfcNo: String?,
    ): String? =
        when (criterion) {
            is RelatedBidNoticeMatchCriterion.Industry -> {
                if (bidClsfcNo != null) {
                    persistenceError("업종 일치 target은 분류번호를 가질 수 없습니다. bidNoticeId=$bidNoticeId")
                }
                null
            }
            is RelatedBidNoticeMatchCriterion.DetailedItem,
            is RelatedBidNoticeMatchCriterion.ItemClassification,
            -> {
                val requiredBidClsfcNo =
                    required(bidClsfcNo, "품목 일치 target의 분류번호가 없습니다. bidNoticeId=$bidNoticeId")
                if (!BidNoticeClassificationIdentityPolicy.isCanonical(requiredBidClsfcNo)) {
                    persistenceError(
                        "품목 일치 target 분류번호가 canonical 형식이 아닙니다. " +
                            "bidNoticeId=$bidNoticeId, bidClsfcNo=$requiredBidClsfcNo",
                    )
                }
                requiredBidClsfcNo
            }
        }

    /** 모든 industry/item query branch가 같은 target 활성 lifecycle 의미를 사용한다. */
    private fun activeTargetCondition(requestedAt: OffsetDateTime): Condition =
        BID_NOTICES.DELETED_AT.isNull
            .and(BID_NOTICES.STATUS.ne(BidNoticeStatus.CANCELLED.name))
            .and(BID_NOTICES.BID_END_DATE.isNull.or(BID_NOTICES.BID_END_DATE.gt(requestedAt)))

    private fun <T : Any> requiredField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T> = table.field(name, type) ?: persistenceError("관련 공고 query 필드가 없습니다. field=$name")

    private fun <T : Any> nullableField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T?> = table.field(name, type) ?: persistenceError("관련 공고 query field가 없습니다. field=$name")

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        enumValues<T>().firstOrNull { it.name == value }
            ?: persistenceError("관련 target enum 값이 올바르지 않습니다. value=$value")

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class MatchRelation(
        val table: Table<out Record>,
        val bidNoticeId: Field<Long>,
        val bidClsfcNo: Field<String?>,
    )

    private data class CandidateRow(
        val bidNoticeId: Long,
        val bidClsfcNo: String?,
        val noticeName: String,
        val bidType: BidType,
        val noticePublishedAt: OffsetDateTime?,
        val estimatedPrice: Long?,
        val vatAmount: Long?,
    )

    private companion object {
        const val MATCH_TABLE = "related_notice_matches"
        const val MATCH_NOTICE_ID = "bid_notice_id"
        const val MATCH_BID_CLSFC_NO = "bid_clsfc_no"
    }
}

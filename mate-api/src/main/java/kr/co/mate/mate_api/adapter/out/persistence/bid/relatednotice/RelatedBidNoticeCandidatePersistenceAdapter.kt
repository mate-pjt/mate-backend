package kr.co.mate.mate_api.adapter.out.persistence.bid.relatednotice

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeSupersededRoundConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.bidNoticeClosingAt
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

/** 같은 업종 또는 품목 번호가 정확히 일치하는 공개 공고를 최신순으로 찾아 다음 페이지 존재 여부와 함께 반환한다. */
@Repository
internal class RelatedBidNoticeCandidatePersistenceAdapter(
    private val dsl: DSLContext,
    private val classificationObservationRelation: BidNoticeClassificationObservationRelation,
    private val participationRegionPublicationReader: BidNoticeParticipationRegionCurrentPublicationReader,
    private val publicationConditionFactory: BidNoticeUserPublicationConditionFactory,
    private val supersededRoundConditionFactory: BidNoticeSupersededRoundConditionFactory,
) : RelatedBidNoticeCandidateQueryPort {
    /** 요청한 업종·품목 번호와 일치하는 후보만 남긴 뒤, 공고 중복 제거와 최신순 정렬 및 다음 페이지 확인을 처리한다. */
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

    /** 업종 검색은 공고 전체를 한 건으로, 품목 검색은 실제로 일치한 분류 가운데 번호가 가장 앞선 한 건을 후보로 만든다. */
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

    /** 한 공고에 일치하는 품목이 여러 개면 분류번호 순으로 가장 앞선 분류 하나만 남긴다. */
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

    /** 현재 페이지에 들어갈 공고만 대상으로 각 공고에서 확인된 분류 수를 한 번에 계산한다. */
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

    /** 업종 검색은 분류번호가 없어야 하고, 품목 검색은 올바른 형식의 실제 분류번호가 있어야 한다. */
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

    /** 업종이나 품목으로 찾은 모든 관련 공고에 동일한 삭제·사용자 공개·옛 차수 제외 기준을 적용한다. */
    private fun activeTargetCondition(requestedAt: OffsetDateTime): Condition =
        BID_NOTICES.DELETED_AT.isNull
            .and(BID_NOTICES.STATUS.ne(BidNoticeStatus.CANCELLED.name))
            .and(bidNoticeClosingAt().isNull.or(bidNoticeClosingAt().gt(requestedAt)))
            .and(publicationConditionFactory.existsFor(BID_NOTICES.ID))
            .and(supersededRoundConditionFactory.notSuperseded())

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

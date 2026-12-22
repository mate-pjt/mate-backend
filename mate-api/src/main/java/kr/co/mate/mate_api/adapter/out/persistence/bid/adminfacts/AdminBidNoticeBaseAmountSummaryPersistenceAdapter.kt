package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregate
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregateRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_CLSFC_NO
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation.Companion.BID_NOTICE_ID
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryFacts
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.springframework.stereotype.Repository
import java.math.BigDecimal

/** page 공고 ID 집합의 공식 값·complete snapshot·분류 catalog 요약을 set-based로 읽는다. */
@Repository
internal class AdminBidNoticeBaseAmountSummaryPersistenceAdapter(
    private val dsl: DSLContext,
    private val amountAggregateRelation: AdminBidNoticeBaseAmountAggregateRelation,
    private val classificationObservationRelation: BidNoticeClassificationObservationRelation,
) : AdminBidNoticeBaseAmountSummaryPort {
    override fun findByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeBaseAmountSummaryFacts> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val amountAggregate = amountAggregateRelation.createForBidNoticeIds(bidNoticeIds)
        amountAggregateRelation.validateCanonicalIdentities(amountAggregate)
        val amounts = readAmounts(amountAggregate)
        val classifications = readClassificationCounts(bidNoticeIds)
        val summaries = readNotices(bidNoticeIds, amounts, classifications)
        if (summaries.keys != bidNoticeIds) consistencyError("관리자 기초금액 summary의 active 공고 집합이 page와 일치하지 않습니다.")
        return summaries
    }

    /** 공고별 aggregate cardinality와 single-value 계산에 필요한 금액 facts를 읽는다. */
    private fun readAmounts(aggregate: AdminBidNoticeBaseAmountAggregate): Map<Long, AmountFacts> =
        dsl
            .select(
                aggregate.bidNoticeId,
                aggregate.canonicalValueCount,
                aggregate.minBaseAmount,
                aggregate.maxBaseAmount,
            ).from(aggregate.table)
            .fetch { row ->
                val bidNoticeId = required(row[aggregate.bidNoticeId], "관리자 기초금액 aggregate 공고 ID가 없습니다.")
                bidNoticeId to
                    AmountFacts(
                        count = required(row[aggregate.canonicalValueCount], "관리자 기초금액 aggregate count가 없습니다."),
                        min = row[aggregate.minBaseAmount],
                        max = row[aggregate.maxBaseAmount],
                    )
            }.toMap()

    /** 공통 observation을 한 번에 읽어 canonical identity를 검산한 뒤 공고별 distinct 수로 접는다. */
    private fun readClassificationCounts(bidNoticeIds: Set<Long>): Map<Long, Int> {
        val observations = classificationObservationRelation.table(bidNoticeIds)
        val noticeId = field(observations, BID_NOTICE_ID, Long::class.java)
        val bidClsfcNo = field(observations, BID_CLSFC_NO, String::class.java)
        val identitiesByNoticeId = mutableMapOf<Long, MutableSet<String>>()
        dsl
            .select(noticeId, bidClsfcNo)
            .from(observations)
            .fetch { row ->
                val id = required(row[noticeId], "관리자 분류 catalog 공고 ID가 없습니다.")
                val identity = required(row[bidClsfcNo], "관리자 분류 catalog에 null 분류 identity가 있습니다. bidNoticeId=$id")
                if (!BidNoticeClassificationIdentityPolicy.isCanonical(identity)) {
                    consistencyError("관리자 분류 catalog identity가 canonical 형식이 아닙니다. bidNoticeId=$id, value=$identity")
                }
                identitiesByNoticeId.getOrPut(id, ::linkedSetOf).add(identity)
            }
        return identitiesByNoticeId.mapValues { (_, identities) -> identities.size }
    }

    /** active 공고와 snapshot pair를 기준 row로 삼아 값이 없는 공고도 summary에 포함한다. */
    private fun readNotices(
        bidNoticeIds: Set<Long>,
        amounts: Map<Long, AmountFacts>,
        classifications: Map<Long, Int>,
    ): Map<Long, AdminBidNoticeBaseAmountSummaryFacts> =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SOURCE_PAYLOAD_ID,
            ).from(BID_NOTICES)
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
            .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(BID_NOTICES.ID.`in`(bidNoticeIds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch { row ->
                val id = required(row[BID_NOTICES.ID], "관리자 기초금액 summary 공고 ID가 없습니다.")
                val bidType = enumValue<BidType>(required(row[BID_NOTICES.BID_TYPE], "관리자 기초금액 summary 업무 유형이 없습니다."))
                val snapshotAt = row[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT]
                val payloadId = row[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SOURCE_PAYLOAD_ID]
                if ((snapshotAt == null) != (payloadId == null)) {
                    consistencyError("관리자 기초금액 complete snapshot pair가 불완전합니다. bidNoticeId=$id")
                }
                val amount = amounts[id] ?: AmountFacts.EMPTY
                validateAmountAggregate(id, amount)
                id to
                    AdminBidNoticeBaseAmountSummaryFacts(
                        bidNoticeId = id,
                        bidType = bidType,
                        knownClassificationCount = if (bidType == BidType.CONSTRUCTION) 0 else classifications[id] ?: 0,
                        providedValueCount = amount.count,
                        minBaseAmount = amount.min,
                        maxBaseAmount = amount.max,
                        lastCompleteSnapshotAt = snapshotAt,
                        lastCompleteSourcePayloadId = payloadId,
                    )
            }.toMap()

    private fun validateAmountAggregate(
        bidNoticeId: Long,
        amount: AmountFacts,
    ) {
        if (amount.count == 0 && (amount.min != null || amount.max != null)) {
            consistencyError("값이 없는 관리자 기초금액 summary에 범위가 있습니다. bidNoticeId=$bidNoticeId")
        }
        if (amount.count > 0 && (amount.min == null || amount.max == null)) {
            consistencyError("값이 있는 관리자 기초금액 summary의 범위가 불완전합니다. bidNoticeId=$bidNoticeId")
        }
        if (amount.min != null && amount.max != null && amount.min > amount.max) {
            consistencyError("관리자 기초금액 summary 범위가 역전됐습니다. bidNoticeId=$bidNoticeId")
        }
    }

    private fun <T : Any> field(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T> = table.field(name, type) ?: consistencyError("관리자 summary relation field가 없습니다. field=$name")

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        enumValues<T>().firstOrNull { it.name == value }
            ?: consistencyError("관리자 기초금액 summary enum 값이 올바르지 않습니다. value=$value")

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: consistencyError(message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class AmountFacts(
        val count: Int,
        val min: BigDecimal?,
        val max: BigDecimal?,
    ) {
        companion object {
            val EMPTY = AmountFacts(0, null, null)
        }
    }
}

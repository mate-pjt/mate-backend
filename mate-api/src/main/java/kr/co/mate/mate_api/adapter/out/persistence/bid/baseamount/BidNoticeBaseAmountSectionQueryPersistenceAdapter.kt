package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionReadModel
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountCollectionStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 공고 state와 모든 active 공식 값을 set-based로 읽고 최신 시도 facts를 결합한다. */
@Repository
internal class BidNoticeBaseAmountSectionQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val collectionFactsReader: BidNoticeBaseAmountSectionCollectionFactsReader,
) : BidNoticeBaseAmountSectionQueryPort {
    /** GOODS/SERVICE 전체 조회도 공고의 active 값 전체를 단일 SQL로 읽어 classification별 조회를 만들지 않는다. */
    override fun findByBidNoticeId(bidNoticeId: Long): BidNoticeBaseAmountSectionReadModel? {
        val state =
            dsl
                .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(bidNoticeId))
                .fetchOne()
                ?.toDomain() ?: return null
        val valueRecords =
            dsl
                .selectFrom(BID_NOTICE_BASE_AMOUNTS)
                .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(bidNoticeId))
                .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_BASE_AMOUNTS.ID)
                .fetch()
        val sourcePayloadIds =
            valueRecords.mapTo(mutableSetOf()) {
                required(it.sourcePayloadId, "활성 기초금액 source payload ID가 없습니다.")
            }
        return BidNoticeBaseAmountSectionReadModel(
            bidNoticeId = bidNoticeId,
            collectionState = state,
            collectionFacts = collectionFactsReader.read(state, sourcePayloadIds),
            values = valueRecords.map { it.toReadModel() },
        )
    }

    private fun BidNoticeBaseAmountCollectionStatesRecord.toDomain() =
        BidNoticeBaseAmountCollectionState(
            id = required(id, "기초금액 collection state ID가 없습니다."),
            bidNoticeId = required(bidNoticeId, "기초금액 collection state 공고 ID가 없습니다."),
            publicationStatus = enumValue(required(publicationStatus, "기초금액 공개 상태가 없습니다.")),
            lastCheckedAt = lastCheckedAt,
            lastCompleteSnapshotAt = lastCompleteSnapshotAt,
            lastCompleteSourcePayloadId = lastCompleteSourcePayloadId,
            nextCheckAt = nextCheckAt,
            recheckEndedAt = recheckEndedAt,
            recheckEndReason = recheckEndReason,
        )

    private fun BidNoticeBaseAmountsRecord.toReadModel() =
        BidNoticeBaseAmountSectionReadModel.Value(
            scope = required(scope, "활성 기초금액 scope가 없습니다."),
            bidClsfcNo = bidClassificationNo,
            baseAmount = required(baseAmount, "활성 기초금액 값이 없습니다."),
            evaluationBaseAmount = evaluationBaseAmount,
            pureConstructionCost = pureConstructionCost,
            availableAmount = availableAmount,
            baseAmountOpenedAt = baseAmountOpenedAt,
            sourceInputAt = required(sourceInputAt, "활성 기초금액 입력시각이 없습니다."),
            reservePriceRangeBeginRate = reservePriceRangeBeginRate,
            reservePriceRangeEndRate = reservePriceRangeEndRate,
            difficultyCoefficient = difficultyCoefficient,
            otherGeneralExpenseBaseRate = otherGeneralExpenseBaseRate,
            generalManagementBaseRate = generalManagementBaseRate,
            profitBaseRate = profitBaseRate,
            laborCostBaseRate = laborCostBaseRate,
            environmentConservationCost = environmentConservationCost,
            subcontractPaymentGuaranteeFee = subcontractPaymentGuaranteeFee,
            remark1 = remark1,
            remark2 = remark2,
        )

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }
            .getOrElse { consistencyError("기초금액 enum 값이 올바르지 않습니다. value=$value") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: consistencyError(message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

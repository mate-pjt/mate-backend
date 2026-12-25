package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal

/** 나라장터의 예정가격 결정 방법 중 예비가격 15개에서 네 개를 뽑는 방법 */
internal const val RESERVE_PRICE_METHOD = "복수예가"

/** 공고의 낙찰하한율, A값, 기초금액을 PostgreSQL에서 읽는다. */
@Repository
internal class BidPriceConditionPersistenceAdapter(
    private val dsl: DSLContext,
    private val classifications: BidNoticeClassificationObservationRelation,
) : BidPriceConditionSourcePort {
    override fun findAll(bidNoticeIds: Collection<Long>): Map<Long, BidPriceConditionReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val includedAValue = includedAValue()
        val closesAt = DSL.coalesce(BID_NOTICES.BID_END_DATE, BID_NOTICES.OPEN_DATE)
        val baseAmounts = findBaseAmounts(bidNoticeIds)
        val classificationNumbers = findClassificationNumbers(bidNoticeIds)
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.PRICE_DECISION_METHOD_NAME,
                closesAt,
                BID_NOTICES.ESTIMATED_PRICE,
                BID_NOTICES.LOWER_BOUND_RATE,
                BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                includedAValue,
            ).from(BID_NOTICES)
            .leftJoin(BID_NOTICE_A_VALUES)
            .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(BID_NOTICES.ID.`in`(bidNoticeIds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch()
            .associate { notice ->
                val bidNoticeId = requireNotNull(notice[BID_NOTICES.ID])
                val businessType = BidType.valueOf(requireNotNull(notice[BID_NOTICES.BID_TYPE]))
                val isConstruction = businessType == BidType.CONSTRUCTION
                val published = baseAmounts[bidNoticeId].orEmpty()
                bidNoticeId to
                    BidPriceConditionReadModel(
                        businessType = businessType,
                        usesReservePrices = notice[BID_NOTICES.PRICE_DECISION_METHOD_NAME] == RESERVE_PRICE_METHOD,
                        closesAt = notice[closesAt],
                        estimatedPrice = notice[BID_NOTICES.ESTIMATED_PRICE],
                        lowerLimitRate = notice[BID_NOTICES.LOWER_BOUND_RATE],
                        aValue = if (isConstruction) notice.toAValue(includedAValue) else BigDecimal.ZERO,
                        baseAmounts =
                            if (isConstruction) {
                                listOf(published[null])
                            } else {
                                classificationNumbers[bidNoticeId].orEmpty().map { published[it] }
                            },
                    )
            }
    }

    /** @return 공고마다의 입찰분류번호별 기초금액. 공사는 분류번호가 null이다. */
    private fun findBaseAmounts(bidNoticeIds: Collection<Long>): Map<Long?, Map<String?, BaseAmount>> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID,
                BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO,
                BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT,
                BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST,
                BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE,
                BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE,
            ).from(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
            .fetch()
            .groupBy { it[BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID] }
            .mapValues { (_, rows) ->
                rows.associate { row ->
                    row[BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO] to
                        BaseAmount(
                            amount = row[BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT]?.takeIf { it.signum() > 0 },
                            pureConstructionCost =
                                row[BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST]?.takeIf { it > 0 }?.toBigDecimal(),
                            reservePriceRangeBeginRate = row[BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE],
                            reservePriceRangeEndRate = row[BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE],
                        )
                }
            }

    /** 기초금액뿐 아니라 구매품목과 개찰결과에서도 확인된 분류까지 모은다. 그래야 아직 금액이 공개되지 않은 분류를 알 수 있다. */
    private fun findClassificationNumbers(bidNoticeIds: Collection<Long>): Map<Long, List<String>> {
        val observed = classifications.table(bidNoticeIds.toSet())
        val bidNoticeId = requireNotNull(observed.field(BidNoticeClassificationObservationRelation.BID_NOTICE_ID, Long::class.java))
        val number = requireNotNull(observed.field(BidNoticeClassificationObservationRelation.BID_CLSFC_NO, String::class.java))
        return dsl.selectDistinct(bidNoticeId, number).from(observed).fetchGroups(bidNoticeId, number)
    }
}

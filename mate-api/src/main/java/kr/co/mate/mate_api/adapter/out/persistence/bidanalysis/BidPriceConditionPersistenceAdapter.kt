package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionReadModel.BaseAmount
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidPriceConditionSourcePort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.math.BigDecimal

/** 공고의 낙찰하한율, A값, 기초금액을 PostgreSQL에서 읽는다. */
@Repository
class BidPriceConditionPersistenceAdapter(
    private val dsl: DSLContext,
) : BidPriceConditionSourcePort {
    override fun find(bidNoticeId: Long): BidPriceConditionReadModel? {
        val includedAValue = includedAValue()
        val notice =
            dsl
                .select(
                    BID_NOTICES.BID_TYPE,
                    BID_NOTICES.ESTIMATED_PRICE,
                    BID_NOTICES.LOWER_BOUND_RATE,
                    BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                    includedAValue,
                ).from(BID_NOTICES)
                .leftJoin(BID_NOTICE_A_VALUES)
                .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .fetchOne() ?: return null
        val businessType = BidType.valueOf(requireNotNull(notice[BID_NOTICES.BID_TYPE]))
        return BidPriceConditionReadModel(
            businessType = businessType,
            estimatedPrice = notice[BID_NOTICES.ESTIMATED_PRICE],
            lowerLimitRate = notice[BID_NOTICES.LOWER_BOUND_RATE],
            aValue = if (businessType == BidType.CONSTRUCTION) notice.toAValue(includedAValue) else BigDecimal.ZERO,
            baseAmounts = findBaseAmounts(bidNoticeId),
        )
    }

    /** 0원은 아직 공개되지 않은 금액이므로 뺀다. */
    private fun findBaseAmounts(bidNoticeId: Long): Map<String?, BaseAmount> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO,
                BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT,
                BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST,
                BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE,
                BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE,
            ).from(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT.gt(BigDecimal.ZERO))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
            .fetch()
            .associate { row ->
                val pureConstructionCost = row[BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST]
                row[BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO] to
                    BaseAmount(
                        amount = requireNotNull(row[BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT]),
                        pureConstructionCost = pureConstructionCost?.takeIf { it > 0 }?.toBigDecimal(),
                        reservePriceRangeBeginRate = row[BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE],
                        reservePriceRangeEndRate = row[BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE],
                    )
            }
}

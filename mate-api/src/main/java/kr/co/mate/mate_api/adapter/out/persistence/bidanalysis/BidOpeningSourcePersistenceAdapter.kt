package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RESERVE_PRICES
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal

/** 개찰 회차 하나의 공고 조건, 예비가격, 참여업체를 PostgreSQL에서 읽는다. */
@Repository
class BidOpeningSourcePersistenceAdapter(
    private val dsl: DSLContext,
) : BidOpeningSourcePort {
    override fun find(
        bidNoticeId: Long,
        bidResultId: Long,
    ): BidOpeningSourceReadModel? {
        val baseConstructionCost = baseConstructionCost()
        val includedAValue = includedAValue()
        val opening =
            dsl
                .select(
                    BID_NOTICES.BID_TYPE,
                    BID_NOTICES.LOWER_BOUND_RATE,
                    BID_NOTICE_RESULTS.BASE_AMOUNT,
                    BID_NOTICE_RESULTS.PLANNED_PRICE,
                    BID_NOTICE_RESULTS.PLANNED_PRICE_PURE_CONSTRUCTION_COST,
                    BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                    includedAValue,
                    baseConstructionCost,
                ).from(BID_NOTICE_RESULTS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                .leftJoin(BID_NOTICE_A_VALUES)
                .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .where(BID_NOTICE_RESULTS.ID.eq(bidResultId))
                .and(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .and(BID_NOTICES.DELETED_AT.isNull)
                .fetchOne() ?: return null
        val isConstruction = opening[BID_NOTICES.BID_TYPE] == BidType.CONSTRUCTION.name
        return BidOpeningSourceReadModel(
            lowerLimitRate = opening[BID_NOTICES.LOWER_BOUND_RATE],
            baseAmount = opening[BID_NOTICE_RESULTS.BASE_AMOUNT],
            plannedPrice = opening[BID_NOTICE_RESULTS.PLANNED_PRICE],
            aValue = if (isConstruction) opening.toAValue(includedAValue) else BigDecimal.ZERO,
            baseConstructionCost = opening[baseConstructionCost]?.takeIf { isConstruction }?.let(BigDecimal::valueOf),
            plannedConstructionCost = opening[BID_NOTICE_RESULTS.PLANNED_PRICE_PURE_CONSTRUCTION_COST]?.takeIf { isConstruction },
            reservePrices = findReservePrices(bidResultId),
            participants = findParticipants(bidResultId),
        )
    }

    /** 입찰분류마다 따로 공개된 순공사원가가 있으면 그 값을, 없으면 공고 전체의 값을 고른다. 0은 공개되지 않은 값이다. */
    private fun baseConstructionCost(): Field<Long?> =
        DSL.field(
            DSL
                .select(BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST)
                .from(BID_NOTICE_BASE_AMOUNTS)
                .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                .and(
                    BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.isNull
                        .or(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.eq(BID_NOTICE_RESULTS.BID_CLSFC_NO)),
                ).and(BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST.gt(0))
                .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.asc().nullsLast())
                .limit(1),
        )

    private fun includedAValue(): Field<BigDecimal?> =
        DSL.field(
            DSL
                .select(DSL.sum(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT))
                .from(BID_NOTICE_A_VALUE_COMPONENTS)
                .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(BID_NOTICE_A_VALUES.ID))
                .and(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED.isTrue),
        )

    /** 공사의 A값은 나라장터가 적용 여부와 금액을 공개한 뒤에만 안다. */
    private fun Record.toAValue(includedAValue: Field<BigDecimal?>): BigDecimal? =
        when (this[BID_NOTICE_A_VALUES.ACQUISITION_STATUS]) {
            BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE.name -> BigDecimal.ZERO
            BidNoticeAValueAcquisitionStatus.PUBLISHED.name -> this[includedAValue] ?: BigDecimal.ZERO
            else -> null
        }

    private fun findReservePrices(bidResultId: Long): List<BidOpeningSourceReadModel.ReservePrice> =
        dsl
            .select(
                BID_NOTICE_RESULT_RESERVE_PRICES.SEQUENCE_NO,
                BID_NOTICE_RESULT_RESERVE_PRICES.CANDIDATE_PRICE,
                BID_NOTICE_RESULT_RESERVE_PRICES.SELECTED,
                BID_NOTICE_RESULT_RESERVE_PRICES.DRAW_COUNT,
            ).from(BID_NOTICE_RESULT_RESERVE_PRICES)
            .where(BID_NOTICE_RESULT_RESERVE_PRICES.BID_RESULT_ID.eq(bidResultId))
            .and(BID_NOTICE_RESULT_RESERVE_PRICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULT_RESERVE_PRICES.SEQUENCE_NO)
            .fetch { row ->
                BidOpeningSourceReadModel.ReservePrice(
                    number = requireNotNull(row[BID_NOTICE_RESULT_RESERVE_PRICES.SEQUENCE_NO]),
                    price = requireNotNull(row[BID_NOTICE_RESULT_RESERVE_PRICES.CANDIDATE_PRICE]),
                    isDrawn = row[BID_NOTICE_RESULT_RESERVE_PRICES.SELECTED] == true,
                    drawCount = row[BID_NOTICE_RESULT_RESERVE_PRICES.DRAW_COUNT],
                )
            }

    /** 한 개찰에는 1만 곳 넘게 참여하기도 하므로 계산에 쓰는 칸만 읽는다. */
    private fun findParticipants(bidResultId: Long): List<BidOpeningSourceReadModel.Participant> =
        dsl
            .select(
                BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT,
                BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_BUSINESS_NO,
            ).from(BID_NOTICE_RESULT_PARTICIPANTS)
            .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.eq(bidResultId))
            .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULT_PARTICIPANTS.SOURCE_ROW_ORDER, BID_NOTICE_RESULT_PARTICIPANTS.ID)
            .fetch { row ->
                BidOpeningSourceReadModel.Participant(
                    openingRank = row[BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK]?.trim()?.toIntOrNull(),
                    companyName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME],
                    ceoName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME],
                    bidAmount = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT],
                    resultRemark = row[BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK],
                    businessNumber = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_BUSINESS_NO]?.replace("-", ""),
                )
            }
}

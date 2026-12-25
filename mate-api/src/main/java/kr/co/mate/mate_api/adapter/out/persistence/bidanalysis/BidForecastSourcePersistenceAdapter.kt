package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastNoticeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOpeningReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.TableField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 계산해 둔 개찰을 공고의 조건과 함께 PostgreSQL에서 묶음으로 읽는다. */
@Repository
class BidForecastSourcePersistenceAdapter(
    private val dsl: DSLContext,
) : BidForecastSourcePort {
    override fun findOpenings(
        openedFrom: OffsetDateTime,
        after: ForecastOpeningReadModel?,
        limit: Int,
    ): List<ForecastOpeningReadModel> {
        val place = DSL.row(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
        val isNext = after?.let { place.gt(it.openedAt, it.bidResultId) } ?: BID_OPENING_ANALYSES.OPENED_AT.ge(openedFrom)
        val needsForecast = DSL.field(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.isNull.and(areAllBaseAmounts(isPublishedInTime()).isTrue))
        return dsl
            .select(
                BID_OPENING_ANALYSES.BID_RESULT_ID,
                BID_OPENING_ANALYSES.OPENED_AT,
                BID_OPENING_ANALYSES.BID_TYPE,
                BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE,
                BID_OPENING_ANALYSES.BASE_AMOUNT,
                BID_OPENING_ANALYSES.A_VALUE,
                BID_OPENING_ANALYSES.BID_RATES,
                BID_NOTICES.LOWER_BOUND_RATE,
                needsForecast,
            ).select(NOTICE_FIELDS)
            .from(BID_OPENING_ANALYSES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .leftJoin(BID_NOTICE_RATE_FORECASTS)
            .on(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(isNext)
            .and(isCalculated())
            .and(BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE.isNotNull)
            .and(BID_NOTICES.LOWER_BOUND_RATE.gt(0.toBigDecimal()))
            // 입찰분류마다 기초금액이 다른 공고는 금액 하나를 추천할 수 없고, 참여 수도 유난히 적어 배우지 않는다.
            .and(areAllBaseAmounts(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT.eq(BID_OPENING_ANALYSES.BASE_AMOUNT)).isDistinctFrom(false))
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
            .limit(limit)
            .fetch { row ->
                val bidRates = requireNotNull(row[BID_OPENING_ANALYSES.BID_RATES])
                ForecastOpeningReadModel(
                    bidResultId = requireNotNull(row[BID_OPENING_ANALYSES.BID_RESULT_ID]),
                    openedAt = requireNotNull(row[BID_OPENING_ANALYSES.OPENED_AT]),
                    notice = row.toNotice(),
                    bidType = BidType.valueOf(requireNotNull(row[BID_OPENING_ANALYSES.BID_TYPE])),
                    reservePriceRange = requireNotNull(row[BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE]).toInt(),
                    lowerLimitRate = requireNotNull(row[BID_NOTICES.LOWER_BOUND_RATE]),
                    baseAmount = requireNotNull(row[BID_OPENING_ANALYSES.BASE_AMOUNT]),
                    aValue = requireNotNull(row[BID_OPENING_ANALYSES.A_VALUE]),
                    bidRates = DoubleArray(bidRates.size) { requireNotNull(bidRates[it]).toRate().toDouble() },
                    needsForecast = row[needsForecast] == true,
                )
            }
    }

    /** 이 개찰과 같은 예비가격 범위가 기초금액과 함께 투찰이 끝나기 전에 공개됐다. */
    private fun isPublishedInTime(): Condition {
        val range = BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE.cast(BigDecimal::class.java)
        return BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT_OPENED_AT
            .lt(DSL.coalesce(BID_NOTICES.BID_END_DATE, BID_NOTICES.OPEN_DATE))
            .and(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE.eq(range.neg()))
            .and(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE.eq(range))
    }

    /** @return 공고의 모든 입찰분류에서 기초금액이 [condition]에 맞는지. 기초금액이 하나도 없으면 null이다. */
    private fun areAllBaseAmounts(condition: Condition): Field<Boolean?> {
        // bool_and는 null을 건너뛰므로, 공개되지 않은 값(null)과의 비교는 거짓으로 바꾼다.
        val matches = DSL.boolAnd(DSL.coalesce(DSL.field(condition), false))
        val isOfNotice = BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID).and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
        return DSL.field(DSL.select(matches).from(BID_NOTICE_BASE_AMOUNTS).where(isOfNotice))
    }

    private fun Record.toNotice() =
        ForecastNoticeReadModel(
            bidNoticeId = requireNotNull(this[BID_NOTICES.ID]),
            successfulBidMethod = this[BID_NOTICES.SUCCESSFUL_BID_METHOD],
            orderingRegionId = this[BID_NOTICES.ORDERING_REGION_ID],
            isLocalRestricted = this[BID_NOTICES.IS_LOCAL_RESTRICTED] == true,
            industries = this[INDUSTRIES]?.filterNotNull()?.sorted()?.joinToString(","),
            regions = this[REGIONS]?.filterNotNull()?.sorted()?.joinToString(","),
        )

    private companion object {
        const val INDUSTRY_NAME_LENGTH = 20

        /** 업종 코드가 없는 옛 업종은 이름의 앞부분으로 구분한다. */
        private val INDUSTRIES =
            distinctOfNotice(
                DSL.coalesce(
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE,
                    DSL.left(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME, INDUSTRY_NAME_LENGTH),
                ),
                BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID,
            ).`as`("industries")

        /** 어느 지역인지 알아내지 못한 항목은 공고에 적힌 이름으로 구분한다. */
        private val REGIONS =
            distinctOfNotice(
                DSL.coalesce(
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID.cast(String::class.java),
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.RAW_REGION_NAME,
                ),
                BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID,
            ).`as`("regions")
        private val NOTICE_FIELDS =
            listOf(
                BID_NOTICES.ID,
                BID_NOTICES.SUCCESSFUL_BID_METHOD,
                BID_NOTICES.ORDERING_REGION_ID,
                BID_NOTICES.IS_LOCAL_RESTRICTED,
                INDUSTRIES,
                REGIONS,
            )

        /** 공고에 딸린 표에서 [value]를 겹치지 않게 모은다. */
        private fun distinctOfNotice(
            value: Field<String?>,
            noticeId: TableField<*, Long?>,
        ): Field<Array<String?>?> =
            DSL.field(DSL.select(DSL.arrayAggDistinct(value)).from(requireNotNull(noticeId.table)).where(noticeId.eq(BID_NOTICES.ID)))
    }
}

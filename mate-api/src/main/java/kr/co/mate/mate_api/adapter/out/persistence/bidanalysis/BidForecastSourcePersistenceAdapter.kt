package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationObservationRelation
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastNoticeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOpeningReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RATE_FORECASTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATIONS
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

/** 계산해 둔 개찰과 투찰이 끝나지 않은 공고를 PostgreSQL에서 묶음으로 읽는다. */
@Repository
internal class BidForecastSourcePersistenceAdapter(
    private val dsl: DSLContext,
    private val classifications: BidNoticeClassificationObservationRelation,
    private val notices: BiddableNoticeConditionFactory,
) : BidForecastSourcePort {
    override fun findOpenings(
        openedFrom: OffsetDateTime,
        after: ForecastOpeningReadModel?,
        limit: Int,
    ): List<ForecastOpeningReadModel> {
        val place = DSL.row(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
        val isNext = after?.let { place.gt(it.openedAt, it.bidResultId) } ?: BID_OPENING_ANALYSES.OPENED_AT.ge(openedFrom)
        val needsForecast = DSL.field(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.isNull.and(isPublishedInTime()))
        val constructionCost = DSL.`when`(BID_OPENING_ANALYSES.BID_TYPE.eq(BidType.CONSTRUCTION.name), pureConstructionCost())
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
                constructionCost,
                needsForecast,
            ).select(NOTICE_FIELDS)
            .from(BID_OPENING_ANALYSES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_OPENING_ANALYSES.BID_NOTICE_ID))
            .leftJoin(BID_NOTICE_RESULTS)
            .on(BID_NOTICE_RESULTS.ID.eq(BID_OPENING_ANALYSES.BID_RESULT_ID))
            .leftJoin(BID_NOTICE_RATE_FORECASTS)
            .on(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(isNext)
            .and(isCalculated())
            .and(BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE.isNotNull)
            .and(BID_NOTICES.LOWER_BOUND_RATE.gt(BigDecimal.ZERO))
            // 입찰분류마다 기초금액이 다른 공고는 금액 하나를 추천할 수 없고, 참여 수도 유난히 적어 배우지 않는다.
            .and(DSL.field(selectOfBaseAmounts(DSL.countDistinct(DSL.nullif(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT, BigDecimal.ZERO)))).le(1))
            .orderBy(BID_OPENING_ANALYSES.OPENED_AT, BID_OPENING_ANALYSES.BID_RESULT_ID)
            .limit(limit)
            .fetch { row ->
                ForecastOpeningReadModel(
                    bidResultId = requireNotNull(row[BID_OPENING_ANALYSES.BID_RESULT_ID]),
                    openedAt = requireNotNull(row[BID_OPENING_ANALYSES.OPENED_AT]),
                    notice = row.toNotice(),
                    bidType = BidType.valueOf(requireNotNull(row[BID_OPENING_ANALYSES.BID_TYPE])),
                    reservePriceRange = requireNotNull(row[BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE]).toInt(),
                    lowerLimitRate = requireNotNull(row[BID_NOTICES.LOWER_BOUND_RATE]),
                    baseAmount = requireNotNull(row[BID_OPENING_ANALYSES.BASE_AMOUNT]),
                    aValue = requireNotNull(row[BID_OPENING_ANALYSES.A_VALUE]),
                    pureConstructionCost = row[constructionCost],
                    bidRates = requireNotNull(row[BID_OPENING_ANALYSES.BID_RATES]).mapNotNull { it?.toRate()?.toDouble() }.toDoubleArray(),
                    needsForecast = row[needsForecast] == true,
                )
            }
    }

    override fun findDueNotices(
        now: OffsetDateTime,
        generatedBefore: OffsetDateTime,
    ): List<ForecastNoticeReadModel> =
        dsl
            .select(NOTICE_FIELDS)
            .from(BID_NOTICES)
            .join(BID_NOTICE_USER_PUBLICATIONS)
            .on(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            // 오래된 예측과, 만든 뒤에 예비가격 범위가 바뀐 예측은 없는 것으로 본다.
            .leftJoin(BID_NOTICE_RATE_FORECASTS)
            .on(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .and(BID_NOTICE_RATE_FORECASTS.GENERATED_AT.ge(generatedBefore))
            .and(FORECAST_RANGE.`in`(selectOfBaseAmounts(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE)))
            .where(BID_NOTICES.DELETED_AT.isNull)
            .and(notices.isOpen(now))
            .and(BID_NOTICES.PRICE_DECISION_METHOD_NAME.eq(RESERVE_PRICE_METHOD))
            .and(BID_NOTICES.LOWER_BOUND_RATE.gt(BigDecimal.ZERO))
            .and(DSL.exists(selectOfBaseAmounts(BID_NOTICE_BASE_AMOUNTS.ID).and(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT.gt(BigDecimal.ZERO))))
            .and(BID_NOTICE_RATE_FORECASTS.BID_NOTICE_ID.isNull)
            .orderBy(BID_NOTICES.ID)
            .fetch { it.toNotice() }

    /** 개찰 분석과 같은 순공사원가다. 기초금액과 함께 공개된 값이 없으면 개찰 결과의 값을 기초금액에 맞춰 되돌리고, 둘 다 없으면 null이다. */
    private fun pureConstructionCost(): Field<BigDecimal?> {
        val published = DSL.field(selectOfBaseAmounts(DSL.max(BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST.cast(BigDecimal::class.java))))
        val plannedPrice = DSL.nullif(BID_NOTICE_RESULTS.PLANNED_PRICE, BigDecimal.ZERO)
        val restored = BID_NOTICE_RESULTS.PLANNED_PRICE_PURE_CONSTRUCTION_COST * BID_OPENING_ANALYSES.BASE_AMOUNT / plannedPrice
        return DSL.coalesce(DSL.nullif(published, BigDecimal.ZERO), DSL.floor(restored))
    }

    /** 투찰할 수 있는 모든 입찰분류에 이 개찰과 같은 기초금액과 예비가격 범위가 투찰이 끝나기 전에 공개됐다. */
    private fun isPublishedInTime(): Condition {
        val range = BID_OPENING_ANALYSES.RESERVE_PRICE_RANGE.cast(BigDecimal::class.java)
        val published =
            selectOfBaseAmounts(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO)
                .and(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT.eq(BID_OPENING_ANALYSES.BASE_AMOUNT))
                .and(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT_OPENED_AT.lt(DSL.coalesce(BID_NOTICES.BID_END_DATE, BID_NOTICES.OPEN_DATE)))
                .and(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE.eq(range.neg()))
                .and(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE.eq(range))
        // 구매품목이나 개찰 결과로만 알려진 분류까지 투찰가 계산기와 같은 목록에서 찾는다.
        val all = classifications.table()
        val number = requireNotNull(all.field(BidNoticeClassificationObservationRelation.BID_CLSFC_NO, String::class.java))
        val noticeId = requireNotNull(all.field(BidNoticeClassificationObservationRelation.BID_NOTICE_ID, Long::class.java))
        val ofNotice = DSL.select(number).from(all).where(noticeId.eq(BID_NOTICES.ID))
        return DSL.exists(published).andNotExists(ofNotice.except(published))
    }

    /** 이 공고의 기초금액 표에서 [value]를 읽는 하위 조회다. 금액을 아직 정하지 않은 0원 줄도 들어 있다. */
    private fun <T> selectOfBaseAmounts(value: Field<T>) =
        DSL
            .select(value)
            .from(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)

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
        private val FORECAST_RANGE = BID_NOTICE_RATE_FORECASTS.RESERVE_PRICE_RANGE.cast(BigDecimal::class.java)

        /** 업종 코드가 없는 옛 업종은 이름의 앞 20자로 구분한다. */
        private val INDUSTRIES =
            distinctOfNotice(
                DSL.coalesce(
                    BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE,
                    DSL.left(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME, 20),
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

package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 예측을 배우고 만드는 데 쓰는 개찰과 공고를 읽는다. */
interface BidForecastSourcePort {
    /**
     * 계산해 둔 개찰을 열린 순서대로 읽는다. 예비가격 범위를 모르는 개찰과 입찰분류마다 기초금액이 다른 공고는 뺀다.
     *
     * @param openedFrom 이 시각부터 열린 개찰
     * @param after 앞서 읽은 마지막 개찰. 처음 읽을 때는 null
     * @param limit 최대 개찰 수
     * @return limit보다 적으면 마지막 묶음이다.
     */
    fun findOpenings(
        openedFrom: OffsetDateTime,
        after: ForecastOpeningReadModel?,
        limit: Int,
    ): List<ForecastOpeningReadModel>

    /**
     * 예비가격으로 예정가격을 정하고 기초금액이 공개된 공고 중, 지금 투찰할 수 있는데 쓸 수 있는 예측이 없는 공고를 모두 찾는다.
     *
     * @param now 투찰 마감이 이 시각 뒤인 공고
     * @param generatedBefore 이 시각 전에 만든 예측은 쓰지 않는다. 만든 뒤에 예비가격 범위가 바뀐 예측도 쓰지 않는다.
     * @return 공고 ID 순서
     */
    fun findDueNotices(
        now: OffsetDateTime,
        generatedBefore: OffsetDateTime,
    ): List<ForecastNoticeReadModel>
}

/** 참여 수와 투찰 자리를 짐작하는 데 쓰는 공고의 조건이다. */
data class ForecastNoticeReadModel(
    val bidNoticeId: Long,
    val successfulBidMethod: String?,
    val orderingRegionId: Long?,
    val isLocalRestricted: Boolean,
    /** 참가할 수 있는 업종과 지역. 정렬해서 이은 값이고, 제한이 없으면 null이다. */
    val industries: String?,
    val regions: String?,
)

/** 끝난 개찰 하나다. */
class ForecastOpeningReadModel(
    val bidResultId: Long,
    val openedAt: OffsetDateTime,
    val notice: ForecastNoticeReadModel,
    val bidType: BidType,
    /** 예비가격 범위. ±2%면 2, ±3%면 3 */
    val reservePriceRange: Int,
    val lowerLimitRate: BigDecimal,
    val baseAmount: BigDecimal,
    val aValue: BigDecimal,
    /** 기초금액에 맞춘 순공사원가. 공사가 아니거나 알 수 없으면 null이다. */
    val pureConstructionCost: BigDecimal?,
    /** 가격으로 겨룬 업체의 투찰 사정률(%). 낮은 값부터다. */
    val bidRates: DoubleArray,
    /** 투찰이 끝나기 전에 기초금액과 예비가격 범위가 공개되어 예측할 수 있었는데, 아직 예측이 없는 공고인지 */
    val needsForecast: Boolean,
)

package kr.co.mate.mate_api.application.port.input.bid.analysis

import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 공고의 AI 투찰가를 조회한다. */
fun interface BidForecastQueryUseCase {
    /**
     * 공고 하나에서 1순위 확률이 높으면서 하한선에 덜 미달하는 금액과 그 근거를 조회한다.
     *
     * @param accountId 로그인한 계정 ID. 같은 회사의 계정에는 같은 금액을, 다른 회사에는 조금 다른 금액을 알려 준다.
     * @param bidNoticeId 공고 ID
     * @return 예측할 수 없는 공고도 정상 결과이며 status에 이유가 담긴다.
     * @throws kr.co.mate.mate_api.global.exception.MateException ID가 양수가 아니면 입력 오류, 공개된 공고가 아니면 조회 대상 없음
     */
    fun getForecast(
        accountId: Long,
        bidNoticeId: Long,
    ): BidForecastResult
}

/** AI 투찰가를 보여 줄 수 있는지와, 없다면 그 이유다. */
enum class BidForecastStatus {
    AVAILABLE,

    /** 조건은 갖췄고 아직 계산하지 않은 공고 */
    PREPARING,

    /** 예측을 만들기 전에 투찰이 끝났거나, 취소되거나 새 차수로 바뀐 공고. 이제 조건이 갖춰져도 만들지 않는다. */
    BID_CLOSED,

    /** 기초금액이나 예비가격 범위가 공개되지 않았거나 분류마다 다른 공고. 기초금액과 함께 공개되는 A값을 모르는 공사도 여기에 든다. */
    BASE_AMOUNT_MISSING,

    /** 예비가격을 뽑지 않는 공고 */
    RESERVE_PRICE_NOT_USED,
    LOWER_LIMIT_MISSING,

    /** 조건이 비슷한 지난 개찰이 모자라거나, 예정가격에 따라 1순위를 가리는 규칙이 달라져 지난 개찰을 배우지 않는 공고 */
    NOT_ENOUGH_OPENINGS,
}

data class BidForecastResult(
    val status: BidForecastStatus,
    /** AVAILABLE이 아니면 null이다. */
    val detail: Detail?,
) {
    /** 확률과 비율은 0부터 1까지, 사정률은 %다. */
    data class Detail(
        val recommended: Bid,
        /** 참여 업체가 1순위를 똑같이 나눠 가진다고 볼 때의 확률 */
        val averageProbability: BigDecimal,
        val expectedCompanyCount: Int,
        /** 실제 참여 수가 열에 여덟 번 들어오는 범위 */
        val expectedCompanyCountLow: Int,
        val expectedCompanyCountHigh: Int,
        /** 업무, 예비가격 범위, 낙찰하한율이 같은 지난 개찰 수 */
        val similarOpeningCount: Int,
        /** 배운 개찰의 첫날과 마지막 날(한국 날짜) */
        val learnedFrom: LocalDate,
        val learnedUntil: LocalDate,
        val generatedAt: OffsetDateTime,
        /** 예정가격이 나올 수 있는 0.1%p 구간. 낮은 사정률부터다. */
        val zones: List<Zone>,
        /** 예정가격이 나올 수 있는 0.05%p 칸. 낮은 사정률부터다. */
        val chances: List<Chance>,
        /** 1순위 확률이 높은 구간부터 열 개까지 */
        val topZones: List<TopZone>,
    )

    /** 어떤 사정률로 투찰할 때의 금액과 예측이다. */
    data class Bid(
        val rate: BigDecimal,
        val bidAmount: BigDecimal,
        val firstPlaceProbability: BigDecimal,
        /** 참여 업체 평균의 몇 배인지 */
        val averageMultiple: BigDecimal,
        /** 예정가격이 이보다 높게 정해져 하한선에 못 미칠 확률 */
        val belowMinimumProbability: BigDecimal,
    )

    data class Zone(
        val fromRate: BigDecimal,
        val plannedPriceShare: BigDecimal,
        val companyShare: BigDecimal,
    )

    data class Chance(
        val fromRate: BigDecimal,
        val firstPlaceProbability: BigDecimal,
    )

    data class TopZone(
        val zone: Zone,
        /** 구간에서 1순위 확률이 더 높은 쪽의 사정률로 투찰하는 경우. 확률은 구간 전체의 평균이다. */
        val bid: Bid,
    )
}

package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.FirstPlaceExpectation
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

/** AI 투찰가를 넣어 본 개찰을 모아 읽는다. */
interface BidForecastScoreReadPort {
    /**
     * 업무, 한국 시각의 달과 주, 예측한 1순위 확률의 구간이 같은 개찰끼리 더한다.
     *
     * @param openedFrom 이 시각부터 열린 개찰만 모은다.
     * @param probabilityEdges 확률의 구간을 나누는 값(0~1). 낮은 값부터다.
     * @return 개찰이 있는 묶음만. 순서는 정하지 않는다.
     */
    fun summarize(
        openedFrom: OffsetDateTime,
        probabilityEdges: List<BigDecimal>,
    ): List<ForecastScoreReadModel>

    /**
     * 실제 참여 업체 수가 예측한 수에서 몇 배 빗나갔는지의 중앙값을 구한다. 많게 본 것과 적게 본 것을 똑같이 센다.
     *
     * @param openedFrom 이 시각부터 열린 개찰만 모은다.
     * @return 1 이상의 배율. 개찰이 없으면 null
     */
    fun findCompanyCountErrorRatio(openedFrom: OffsetDateTime): Double?

    /**
     * 최근에 열린 개찰을 읽는다.
     *
     * @param openedFrom 이 시각부터 열린 개찰만 모은다.
     * @param limit 최대 개찰 수
     * @return 최근 것부터
     */
    fun findRecent(
        openedFrom: OffsetDateTime,
        limit: Int,
    ): List<ScoredOpeningReadModel>
}

/** 업무, 달, 주, 확률 구간이 같은 개찰을 더한 값이다. */
data class ForecastScoreReadModel(
    val bidType: BidType,
    /** 개찰한 달. 한 주가 두 달에 걸치면 달마다 따로 더한다. */
    val month: YearMonth,
    /** 그 주의 월요일 */
    val weekStart: LocalDate,
    /** 확률 구간의 순서. 가장 낮은 구간이 0이다. */
    val probabilityBand: Int,
    val period: BidOpeningPeriodReadModel,
    val openingCount: Int,
    val backtestCount: Int,
    /** AI 투찰가의 1순위 기대값. 평균은 참여 업체에 한 곳을 더해 구한다. */
    val expectation: FirstPlaceExpectation,
    /** 실제 1순위 업체의 1순위 기대값. 1순위가 없던 개찰은 넣지 않으므로 둘 다 0일 수 있다. */
    val actualExpectation: FirstPlaceExpectation,
    /** 실제 1순위 업체가 있던 개찰 수 */
    val actualFirstPlaceCount: Int,
    /** 그중 AI 투찰가의 1순위 확률이 실제 1순위 업체의 금액보다 높았던 개찰 수 */
    val betterThanActualCount: Int,
    /** 예측한 1순위 확률을 더한 값 */
    val predictedCount: Double,
    /** 혼자 1순위였을 개찰 수. 같은 금액을 낸 업체가 있으면 추첨으로 정하므로 세지 않는다. */
    val firstPlaceCount: Int,
    val topTenCount: Int,
    val belowMinimumCount: Int,
    /** 실제 참여 업체 수가 예상한 범위 안에 들어온 개찰 수 */
    val companyCountInRange: Int,
)

data class ScoredOpeningReadModel(
    val bidNoticeId: Long,
    val noticeName: String,
    val openedAt: OffsetDateTime,
    val plannedPriceRate: BigDecimal,
    val outcome: ForecastOutcomeReadModel,
)

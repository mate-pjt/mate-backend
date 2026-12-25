package kr.co.mate.mate_api.application.port.input.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** AI 투찰가를 끝난 개찰에 넣어 본 결과를 모아 얼마나 맞았는지 알려 준다. */
interface BidForecastScorecardQueryUseCase {
    /**
     * 지난 석 달과 이번 달에 열린 개찰의 성적을 모은다. 잘 맞은 개찰만 고르지 않고, AI 투찰가를 넣어 본 개찰을 모두 센다.
     *
     * @return 넣어 본 개찰이 없으면 요약이 null이고 목록이 모두 빈 성적
     */
    fun getScorecard(): BidForecastScorecardResult
}

/** AI 투찰가의 성적이다. 비율과 확률은 0부터 1까지, 사정률은 기초금액 대비 %다. */
data class BidForecastScorecardResult(
    val summary: Summary?,
    /** 개찰이 많은 업무부터 */
    val byType: List<TypeScore>,
    /** 오래된 달부터 */
    val byMonth: List<MonthScore>,
    /** 오래된 주부터 */
    val byWeek: List<WeekScore>,
    /** 예측한 1순위 확률이 낮은 구간부터. 개찰이 없는 구간은 뺀다. */
    val calibration: List<Calibration>,
    /** 최근에 열린 개찰 최대 10건 */
    val recent: List<ScoredOpening>,
) {
    data class Summary(
        /** 모은 개찰의 첫날과 마지막 날 */
        val from: LocalDate,
        val to: LocalDate,
        val openingCount: Int,
        /** 개찰이 끝난 뒤에, 그 개찰 전까지의 자료만으로 예측한 개찰 수 */
        val backtestOpeningCount: Int,
        /** AI 투찰가의 1순위 확률을 모두 더한 값 */
        val expectedFirstPlaceCount: BigDecimal,
        /** 참여 업체와 AI가 1순위를 똑같이 나눠 가진다고 볼 때의 값 */
        val averageFirstPlaceCount: BigDecimal,
        val averageMultiple: BigDecimal,
        /**
         * 이번 추첨에서 AI 투찰가가 혼자 1순위였을 개찰 수. 같은 금액을 낸 업체가 있으면 추첨으로 정하므로 세지 않는다.
         * 모두 하한선에 못 미쳐 유찰된 개찰은 결과 자료에 없어 [expectedFirstPlaceCount]보다 적게 나오는 편이다.
         */
        val firstPlaceCount: Int,
        /** 실제 1순위 업체들이 넣은 금액은 평균의 몇 배로 유리했는지. 1순위가 나온 개찰이 없으면 null이다. */
        val actualFirstPlaceMultiple: BigDecimal?,
        /** 실제 참여 업체 수가 예측한 수에서 보통 몇 배 빗나갔는지. 1이면 꼭 맞은 것이다. */
        val companyCountErrorRatio: BigDecimal,
        /** 실제 참여 업체 수가 예상한 범위 안에 들어온 비율 */
        val companyCountCoverage: BigDecimal,
    )

    data class TypeScore(
        val bidType: BidType,
        val openingCount: Int,
        val averageMultiple: BigDecimal,
        /** AI 투찰가가 낙찰하한선에 미달한 비율 */
        val belowMinimumShare: BigDecimal,
        /** AI 투찰가가 10위 안에 든 비율 */
        val topTenShare: BigDecimal,
    )

    data class MonthScore(
        val month: YearMonth,
        val openingCount: Int,
        val averageMultiple: BigDecimal,
        /** AI 투찰가의 1순위 확률이 실제 1순위 업체의 금액보다 높았던 비율. 1순위가 없던 개찰은 빼고 세며, 셀 개찰이 없으면 null이다. */
        val betterThanFirstPlaceShare: BigDecimal?,
        /** AI 투찰가가 낙찰하한선에 미달한 비율 */
        val belowMinimumShare: BigDecimal,
        /** AI 투찰가가 10위 안에 든 비율 */
        val topTenShare: BigDecimal,
    )

    data class WeekScore(
        /** 그 주의 월요일 */
        val weekStart: LocalDate,
        val openingCount: Int,
        val averageMultiple: BigDecimal,
    )

    /** 1순위 확률을 비슷하게 예측한 개찰끼리 묶어, 예측대로 1순위가 나왔는지 견준 값이다. */
    data class Calibration(
        val fromProbability: BigDecimal,
        /** 가장 높은 구간은 null이다. */
        val toProbability: BigDecimal?,
        val openingCount: Int,
        /** 개찰 전 자료로 예측한 1순위 확률을 더한 값 */
        val predictedCount: BigDecimal,
        /** 개찰이 끝난 뒤 실제 투찰 금액으로 다시 구한 1순위 확률을 더한 값. 예측이 맞았는지는 이 값과 견준다. */
        val expectedCount: BigDecimal,
        /** 이번 추첨에서 혼자 1순위였을 개찰 수. 모두 하한선에 못 미쳐 유찰된 개찰은 결과 자료에 없어 [expectedCount]보다 적게 나오는 편이다. */
        val actualCount: Int,
    )

    data class ScoredOpening(
        val bidNoticeId: Long,
        val openedOn: LocalDate,
        val noticeName: String,
        val companyCount: Int,
        val forecastRate: BigDecimal,
        val forecastAmount: BigDecimal,
        val plannedPriceRate: BigDecimal,
        val position: BidAmountPosition,
        val openingRank: Int?,
        /** AI 투찰가를 포함해 같은 금액을 낸 업체 수. 2 이상이면 순위를 함께 받고, 누가 앞설지는 추첨으로 정한다. */
        val sameAmountCompanyCount: Int,
        val averageMultiple: BigDecimal,
    )
}

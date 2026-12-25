package kr.co.mate.mate_api.application.port.input.bid.analysis

import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceTendency
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** 발주기관마다 예정가격이 어떻게 나왔고 업체들이 어디에 몰렸는지 알려 준다. 계산해 둔 개찰만 읽는다. */
interface AgencyAnalysisQueryUseCase {
    /**
     * 분석할 수 있는 발주기관을 찾는다.
     *
     * @param period 모을 기간과 업무
     * @param keyword 기관명의 일부. 비었거나 null이면 모든 기관에서 찾는다.
     * @return 개찰이 많은 기관부터 최대 100곳
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이 3, 6, 12개월이 아니거나 검색어가 50자를 넘은 경우
     */
    fun findAgencies(
        period: BidAnalysisPeriodQuery,
        keyword: String?,
    ): List<AgencySummaryResult>

    /**
     * 발주기관 하나의 개찰을 모아 분석한다.
     *
     * @param agencyId 발주기관 목록과 투찰 성적이 알려 준 기관 ID
     * @param period 모을 기간과 업무
     * @return 기간 안에 분석할 개찰이 없으면 요약이 null이고 목록이 모두 빈 분석
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이나 기관 ID가 범위를 벗어났거나 없는 기관인 경우
     */
    fun getAgency(
        agencyId: Int,
        period: BidAnalysisPeriodQuery,
    ): AgencyAnalysisResult
}

data class AgencySummaryResult(
    val agencyId: Int,
    val agencyName: String,
    val openingCount: Int,
    val medianCompanyCount: Int,
    /** 예정가격이 기초금액의 몇 %였는지의 평균 */
    val averageRate: BigDecimal,
)

/** 발주기관 하나의 분석이다. 비율은 0부터 1까지, 사정률은 기초금액 대비 %다. */
data class AgencyAnalysisResult(
    val agencyId: Int,
    val agencyName: String,
    /** 분석한 개찰의 첫날과 마지막 날 */
    val from: LocalDate,
    val to: LocalDate,
    val summary: Summary?,
    /** 예정가격이 나올 수 있거나 실제로 나온 범위를 0.1%p씩 나눈 분포. 낮은 구간부터 온다. 범위 밖에 넣은 투찰도 비율의 분모에는 들어간다. */
    val zones: List<RateZone>,
    /** 최근 개찰을 오래된 것부터 최대 100건 */
    val history: List<Opening>,
    /** 오래된 달부터 */
    val months: List<Month>,
    /** 예비가격 1번부터 15번까지 */
    val numbers: List<DrawnNumber>,
    /** 많이 투찰한 업체 최대 10곳 */
    val regulars: List<Regular>,
    /** 참여 업체가 적은 묶음부터. 개찰이 없는 묶음은 뺀다. */
    val gaps: List<FirstPlaceGap>,
) {
    data class Summary(
        val openingCount: Int,
        val medianCompanyCount: Int,
        val averageRate: BigDecimal,
        val medianRate: BigDecimal,
        /** 최근 20건의 평균. 개찰이 20건이 안 되면 null이다. */
        val recentAverageRate: BigDecimal?,
        /** 가장 자주 쓴 예비가격 범위. ±2%면 2, ±3%면 3이고 알 수 없으면 null이다. */
        val reservePriceRange: Int?,
        /** 예정가격이 추첨 확률대로 나왔는지. 업체가 20곳 넘게 참여한 개찰만 본다. */
        val drawVerdict: PlannedPriceTendency,
        /** 투찰 중에서 업체가 기간 안에 이 기관에 처음 넣은 투찰의 비율 */
        val newcomerShare: BigDecimal,
        /** 1순위 중에서 두 번 이상 1순위가 된 업체가 가져간 비율. 공동 1순위는 업체마다 센다. */
        val repeatedWinnerShare: BigDecimal,
    )

    data class RateZone(
        val fromRate: BigDecimal,
        /** 예정가격이 이 구간에 나온 개찰 수 */
        val openingCount: Int,
        /** 추첨 확률대로라면 예정가격이 이 구간에 나올 비율 */
        val expectedShare: BigDecimal,
        /** 참여 업체가 이 구간에 투찰한 비율 */
        val companyShare: BigDecimal,
    )

    data class Opening(
        val bidNoticeId: Long,
        val openedOn: LocalDate,
        val noticeName: String,
        val plannedPriceRate: BigDecimal,
        /** 1순위가 없던 개찰이면 null이다. */
        val firstPlaceRate: BigDecimal?,
        val companyCount: Int,
    )

    data class Month(
        val month: YearMonth,
        val openingCount: Int,
        val averageRate: BigDecimal,
        val lowestRate: BigDecimal,
        val highestRate: BigDecimal,
        val medianCompanyCount: Int,
    )

    data class DrawnNumber(
        val number: Int,
        val drawnCount: Int,
    )

    data class Regular(
        val bidderId: Int,
        val companyName: String,
        val bidCount: Int,
        val firstPlaceCount: Int,
        val averageMultiple: BigDecimal,
    )

    /** 참여 업체 수가 비슷한 개찰에서 1순위가 하한선에 얼마나 붙었는지다. */
    data class FirstPlaceGap(
        val fromCompanyCount: Int,
        /** 가장 많은 묶음은 null이다. */
        val toCompanyCount: Int?,
        val openingCount: Int,
        /** 1순위의 사정률에서 예정가격의 사정률을 뺀 값(%p)의 중앙값 */
        val medianGap: BigDecimal,
    )
}

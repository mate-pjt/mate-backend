package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencySummaryResult
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceTendency
import java.math.BigDecimal
import java.time.LocalDate

/** 분석할 수 있는 발주기관이다. */
data class AgencySummaryResponse(
    val agencyId: Int,
    val agencyName: String,
    val openingCount: Int,
    val medianCompanyCount: Int,
    val averageRate: BigDecimal,
)

/** 발주기관 하나의 분석이다. 비율(share)은 0부터 1까지, 사정률(rate)은 %다. */
data class AgencyAnalysisResponse(
    val agencyId: Int,
    val agencyName: String,
    val from: LocalDate,
    val to: LocalDate,
    val summary: Summary?,
    val zones: List<RateZone>,
    val history: List<Opening>,
    val months: List<Month>,
    val numbers: List<DrawnNumber>,
    val regulars: List<Regular>,
    val gaps: List<FirstPlaceGap>,
) {
    data class Summary(
        val openingCount: Int,
        val medianCompanyCount: Int,
        val averageRate: BigDecimal,
        val medianRate: BigDecimal,
        val recentAverageRate: BigDecimal?,
        val reservePriceRange: Int?,
        val drawVerdict: PlannedPriceTendency,
        val newcomerShare: BigDecimal,
        val repeatedWinnerShare: BigDecimal,
    )

    data class RateZone(
        val fromRate: BigDecimal,
        val openingCount: Int,
        val expectedShare: BigDecimal,
        val companyShare: BigDecimal,
    )

    data class Opening(
        val bidNoticeId: Long,
        val openedOn: LocalDate,
        val noticeName: String,
        val plannedPriceRate: BigDecimal,
        val firstPlaceRate: BigDecimal?,
        val companyCount: Int,
    )

    data class Month(
        /** 예: 2026-12 */
        val month: String,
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

    data class FirstPlaceGap(
        val fromCompanyCount: Int,
        val toCompanyCount: Int?,
        val openingCount: Int,
        val medianGap: BigDecimal,
    )
}

/**
 * 찾은 발주기관을 HTTP 응답으로 옮긴다.
 *
 * @receiver 분석할 수 있는 발주기관
 * @return 화면이 고를 기관 ID와 요약
 */
fun AgencySummaryResult.toResponse() = AgencySummaryResponse(agencyId, agencyName, openingCount, medianCompanyCount, averageRate)

/**
 * 모은 분석을 HTTP 응답으로 옮긴다.
 *
 * @receiver 발주기관 하나의 분석
 * @return 사업자번호가 없는 응답
 */
fun AgencyAnalysisResult.toResponse() =
    AgencyAnalysisResponse(
        agencyId = agencyId,
        agencyName = agencyName,
        from = from,
        to = to,
        summary = summary?.toResponse(),
        zones = zones.map { AgencyAnalysisResponse.RateZone(it.fromRate, it.openingCount, it.expectedShare, it.companyShare) },
        history = history.map { it.toResponse() },
        months = months.map { it.toResponse() },
        numbers = numbers.map { AgencyAnalysisResponse.DrawnNumber(it.number, it.drawnCount) },
        regulars =
            regulars.map {
                AgencyAnalysisResponse.Regular(it.bidderId, it.companyName, it.bidCount, it.firstPlaceCount, it.averageMultiple)
            },
        gaps = gaps.map { AgencyAnalysisResponse.FirstPlaceGap(it.fromCompanyCount, it.toCompanyCount, it.openingCount, it.medianGap) },
    )

private fun AgencyAnalysisResult.Summary.toResponse() =
    AgencyAnalysisResponse.Summary(
        openingCount = openingCount,
        medianCompanyCount = medianCompanyCount,
        averageRate = averageRate,
        medianRate = medianRate,
        recentAverageRate = recentAverageRate,
        reservePriceRange = reservePriceRange,
        drawVerdict = drawVerdict,
        newcomerShare = newcomerShare,
        repeatedWinnerShare = repeatedWinnerShare,
    )

private fun AgencyAnalysisResult.Opening.toResponse() =
    AgencyAnalysisResponse.Opening(
        bidNoticeId = bidNoticeId,
        openedOn = openedOn,
        noticeName = noticeName,
        plannedPriceRate = plannedPriceRate,
        firstPlaceRate = firstPlaceRate,
        companyCount = companyCount,
    )

private fun AgencyAnalysisResult.Month.toResponse() =
    AgencyAnalysisResponse.Month(
        month = month.toString(),
        openingCount = openingCount,
        averageRate = averageRate,
        lowestRate = lowestRate,
        highestRate = highestRate,
        medianCompanyCount = medianCompanyCount,
    )

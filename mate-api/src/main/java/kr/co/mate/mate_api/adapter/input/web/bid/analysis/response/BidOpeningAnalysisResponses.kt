package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidCompetitionResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidReservePriceDrawResult
import kr.co.mate.mate_api.domain.bidanalysis.BidMinimumAmountBasis
import java.math.BigDecimal

/** 공고 상세의 개찰 분석 카드가 쓰는 회차 요약이다. 비율은 %, 확률은 0~1이다. */
data class BidOpeningSummaryResponse(
    val status: BidOpeningAnalysisStatus,
    val competition: Competition?,
    val draw: Draw?,
) {
    data class Competition(
        val baseAmount: BigDecimal,
        val plannedPrice: BigDecimal,
        val plannedPriceRate: BigDecimal,
        val lowerLimitRate: BigDecimal,
        val aValue: BigDecimal,
        val minimumAmount: BigDecimal,
        val minimumAmountBasis: BidMinimumAmountBasis,
        val lowerLimitAmount: BigDecimal,
        val constructionCostAmount: BigDecimal?,
        val companyCount: Int,
        val belowMinimumCompanyCount: Int,
        val firstPlace: BidOpeningCompanyResponse?,
        val mostFavorable: BidOpeningCompanyResponse,
        val rateZones: List<RateZone>,
        val companyCountBelowZones: Int,
        val companyCountAboveZones: Int,
    )

    data class RateZone(
        val fromRate: BigDecimal,
        val plannedPriceCombinationCount: Int,
        val companyCount: Int,
        val firstPlaceCombinationCount: Int,
    )

    data class Draw(
        val reservePrices: List<ReservePrice>,
        val averageRate: BigDecimal,
        val lowerCombinationCount: Int,
        val sameCombinationCount: Int,
        val lowestRate: BigDecimal,
        val highestRate: BigDecimal,
    )

    data class ReservePrice(
        val number: Int,
        val price: BigDecimal,
        val rate: BigDecimal,
        val isDrawn: Boolean,
        val drawCount: Int?,
    )
}

/** 개찰 분석 화면의 업체 한 줄이다. 사업자번호는 넣지 않는다. */
data class BidOpeningCompanyResponse(
    val openingRank: Int?,
    val bidderId: Int?,
    val companyName: String?,
    val ceoName: String?,
    val bidAmount: BigDecimal,
    val bidRate: BigDecimal,
    val position: BidAmountPosition,
    val belowMinimumOrder: Int?,
    val combinationCount: Int,
    val sameAmountCompanyCount: Int,
    val firstPlaceProbability: BigDecimal,
    val averageMultiple: BigDecimal,
    val resultRemark: String?,
)

/**
 * 계산한 요약을 HTTP 응답으로 옮긴다.
 *
 * @receiver 회차 하나의 분석 요약
 * @return 계산할 수 없는 부분은 null인 응답
 */
fun BidOpeningSummaryResult.toResponse() = BidOpeningSummaryResponse(status, competition?.toResponse(), draw?.toResponse())

private fun BidCompetitionResult.toResponse() =
    BidOpeningSummaryResponse.Competition(
        baseAmount = baseAmount,
        plannedPrice = plannedPrice,
        plannedPriceRate = plannedPriceRate,
        lowerLimitRate = lowerLimitRate,
        aValue = aValue,
        minimumAmount = minimumAmount.amount,
        minimumAmountBasis = minimumAmount.basis,
        lowerLimitAmount = minimumAmount.lowerLimitAmount,
        constructionCostAmount = minimumAmount.constructionCostAmount,
        companyCount = companyCount,
        belowMinimumCompanyCount = belowMinimumCompanyCount,
        firstPlace = firstPlace?.toResponse(),
        mostFavorable = mostFavorable.toResponse(),
        rateZones =
            rateZones.map {
                BidOpeningSummaryResponse.RateZone(
                    it.fromRate,
                    it.plannedPriceCombinationCount,
                    it.companyCount,
                    it.firstPlaceCombinationCount,
                )
            },
        companyCountBelowZones = companyCountBelowZones,
        companyCountAboveZones = companyCountAboveZones,
    )

private fun BidReservePriceDrawResult.toResponse() =
    BidOpeningSummaryResponse.Draw(
        reservePrices =
            reservePrices.map {
                BidOpeningSummaryResponse.ReservePrice(
                    it.number,
                    it.price,
                    it.rate,
                    it.isDrawn,
                    it.drawCount,
                )
            },
        averageRate = averageRate,
        lowerCombinationCount = lowerCombinationCount,
        sameCombinationCount = sameCombinationCount,
        lowestRate = lowestRate,
        highestRate = highestRate,
    )

/**
 * 업체 한 곳의 결과를 HTTP 응답으로 옮긴다.
 *
 * @receiver 가격으로 겨룬 업체 하나의 계산 결과
 * @return 사업자번호가 없는 응답
 */
fun BidOpeningCompanyResult.toResponse() =
    BidOpeningCompanyResponse(
        openingRank = openingRank,
        bidderId = bidderId,
        companyName = companyName,
        ceoName = ceoName,
        bidAmount = bidAmount,
        bidRate = bidRate,
        position = position,
        belowMinimumOrder = belowMinimumOrder,
        combinationCount = combinationCount,
        sameAmountCompanyCount = sameAmountCompanyCount,
        firstPlaceProbability = firstPlaceProbability,
        averageMultiple = averageMultiple,
        resultRemark = resultRemark,
    )

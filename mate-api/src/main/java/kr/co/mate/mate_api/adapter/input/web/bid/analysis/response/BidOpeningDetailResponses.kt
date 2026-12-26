package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderRowResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPlannedPriceResult
import java.math.BigDecimal

/** 가격으로 겨룬 업체 한 쪽이다. */
data class BidOpeningCompanyPageResponse(
    val companies: List<BidOpeningCompanyResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Int,
    val totalPages: Int,
    val hasNext: Boolean,
)

/** 사정률 구간을 낮은 금액부터 펼친 한 쪽이다. */
data class BidOpeningLadderPageResponse(
    val rows: List<Row>,
    val page: Int,
    val size: Int,
    val totalElements: Int,
    val totalPages: Int,
    val hasNext: Boolean,
) {
    /** 예정가격 후보와 업체 중 하나만 있다. */
    data class Row(
        val plannedPrice: BidPlannedPriceResponse?,
        val company: BidOpeningCompanyResponse?,
    )
}

/** 추첨으로 나올 수 있는 예정가격 하나와, 그 가격이 뽑혔을 때의 결과다. */
data class BidPlannedPriceResponse(
    val price: BigDecimal,
    val rate: BigDecimal,
    val combinationCount: Int,
    val isActual: Boolean,
    val minimumAmount: BigDecimal,
    val firstPlaceAmount: BigDecimal?,
    val firstPlaceCompanyCount: Int,
    val firstPlaceCompanyName: String?,
)

/** 한 업체가 어떤 금액을 냈을 때의 결과다. */
data class BidAmountOutcomeResponse(
    val bidAmount: BigDecimal,
    val bidRate: BigDecimal,
    val position: BidAmountPosition,
    val expectedRank: Int?,
    val belowMinimumOrder: Int?,
    val combinationCount: Int,
    val sameAmountCompanyCount: Int,
    val firstPlaceProbability: BigDecimal,
    val averageMultiple: BigDecimal,
)

/**
 * 업체 한 쪽을 HTTP 응답으로 옮긴다.
 *
 * @receiver 정렬해 자른 업체
 * @return 사업자번호가 없는 응답
 */
fun BidOpeningPageResult<BidOpeningCompanyResult>.toCompanyPageResponse() =
    BidOpeningCompanyPageResponse(items.map { it.toResponse() }, page, size, totalElements, totalPages, hasNext)

/**
 * 구간 한 쪽을 HTTP 응답으로 옮긴다.
 *
 * @receiver 예정가격 후보와 업체가 섞인 줄
 * @return 줄마다 둘 중 하나만 채운 응답
 */
fun BidOpeningPageResult<BidOpeningLadderRowResult>.toLadderPageResponse() =
    BidOpeningLadderPageResponse(
        rows =
            items.map { row ->
                when (row) {
                    is BidOpeningLadderRowResult.PlannedPrice ->
                        BidOpeningLadderPageResponse.Row(
                            row.plannedPrice.toResponse(),
                            company = null,
                        )
                    is BidOpeningLadderRowResult.Company -> BidOpeningLadderPageResponse.Row(plannedPrice = null, row.company.toResponse())
                }
            },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

/**
 * 예정가격 하나의 결과를 HTTP 응답으로 옮긴다.
 *
 * @receiver 추첨으로 나올 수 있는 예정가격과 그때의 1순위
 * @return 1순위가 없으면 금액과 업체명이 null이고, 같은 금액을 낸 업체가 여러 곳이면 업체명만 null인 응답
 */
fun BidPlannedPriceResult.toResponse() =
    BidPlannedPriceResponse(
        price = price,
        rate = rate,
        combinationCount = combinationCount,
        isActual = isActual,
        minimumAmount = minimumAmount,
        firstPlaceAmount = firstPlaceAmount,
        firstPlaceCompanyCount = firstPlaceCompanyCount,
        firstPlaceCompanyName = firstPlaceCompanyName,
    )

/**
 * 금액을 바꿔 본 결과를 HTTP 응답으로 옮긴다.
 *
 * @receiver 한 업체가 어떤 금액을 냈을 때의 결과
 * @return 탈락하면 expectedRank가 null인 응답
 */
fun BidAmountOutcomeResult.toResponse() =
    BidAmountOutcomeResponse(
        bidAmount = bidAmount,
        bidRate = bidRate,
        position = position,
        expectedRank = expectedRank,
        belowMinimumOrder = belowMinimumOrder,
        combinationCount = combinationCount,
        sameAmountCompanyCount = sameAmountCompanyCount,
        firstPlaceProbability = firstPlaceProbability,
        averageMultiple = averageMultiple,
    )

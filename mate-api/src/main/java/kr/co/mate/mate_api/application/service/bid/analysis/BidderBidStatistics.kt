package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderBidResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadModel
import kr.co.mate.mate_api.domain.bidanalysis.BidAmountOutcome
import kr.co.mate.mate_api.domain.bidanalysis.FirstPlaceExpectation
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceZones
import java.math.BigDecimal
import java.math.RoundingMode

/** 다시 계산할 수 있던 투찰 하나다. */
internal class CalculatedBid(
    val opening: BidderBidReadModel,
    val calculation: BidderBidReadModel.Calculation,
) {
    val mine: BidStandingReadModel = calculation.mine

    companion object {
        /** @return 계산할 수 없는 개찰을 뺀 투찰 */
        fun from(bids: List<BidderBidReadModel>): List<CalculatedBid> =
            bids.mapNotNull { bid -> bid.calculation?.let { CalculatedBid(bid, it) } }
    }
}

/**
 * 한 업체의 투찰을 모아 성적을 셈한다.
 *
 * @param bids 다시 계산할 수 있던 투찰을 오래된 것부터. 한 건 이상이어야 한다.
 */
internal class BidderBidStatistics(
    private val bids: List<CalculatedBid>,
) {
    /**
     * 1순위 횟수와 기대값을 모은다.
     *
     * @param excludedOpeningCount 다시 계산할 수 없어서 뺀 투찰 수
     */
    fun summary(excludedOpeningCount: Int): BidderPerformanceResult.Summary {
        val expectation = bids.expectation()
        return BidderPerformanceResult.Summary(
            openingCount = bids.size,
            excludedOpeningCount = excludedOpeningCount,
            firstPlaceCount = bids.count { it.mine.isFirstPlace() },
            expectedFirstPlaceCount = expectation.expectedCount.rounded(COUNT_SCALE),
            averageFirstPlaceCount = expectation.averageCount.rounded(COUNT_SCALE),
            averageMultiple = expectation.roundedMultiple(),
            belowMinimumCount = bids.count { it.mine.position == BidAmountPosition.BELOW_MINIMUM },
            medianCompanyCount = bids.map { it.opening.companyCount }.median(),
            forecast = forecast(),
        )
    }

    /** AI 투찰가는 참여 업체에 한 곳을 더 넣고 채점하므로 평균도 한 곳을 더해 구한다. */
    private fun forecast(): BidderPerformanceResult.Forecast? {
        val scored = bids.filter { it.calculation.forecast != null }
        if (scored.isEmpty()) return null
        val expectation =
            FirstPlaceExpectation.of(scored.mapNotNull { bid -> bid.calculation.forecast?.toBid(bid.opening.companyCount + 1) })
        return BidderPerformanceResult.Forecast(
            openingCount = scored.size,
            expectedFirstPlaceCount = expectation.expectedCount.rounded(COUNT_SCALE),
            averageMultiple = expectation.roundedMultiple(),
            bidderExpectedFirstPlaceCount = scored.expectation().expectedCount.rounded(COUNT_SCALE),
        )
    }

    /** @return 예정가격이 나올 수 있는 구간과 이 업체가 투찰한 구간을 모두 담아 이어진 0.1%p 구간. 예비가격 범위를 모르면 빈 목록 */
    fun rateZones(): List<BidderPerformanceResult.RateZone> {
        val reservePriceRanges = bids.mapNotNull { it.calculation.reservePriceRange }
        if (reservePriceRanges.isEmpty()) return emptyList()
        val bidCounts = bids.groupingBy { PlannedPriceZones.startOf(it.mine.rate) }.eachCount()
        return PlannedPriceZones.STARTS
            .zip(PlannedPriceZones.plannedPriceShares(reservePriceRanges)) { from, plannedPriceShare ->
                BidderPerformanceResult.RateZone(
                    fromRate = from,
                    plannedPriceShare = plannedPriceShare.rounded(SHARE_SCALE),
                    bidShare = ((bidCounts[from] ?: 0).toDouble() / bids.size).rounded(SHARE_SCALE),
                )
            }.dropWhile { it.isEmpty() }
            .dropLastWhile { it.isEmpty() }
    }

    private fun BidderPerformanceResult.RateZone.isEmpty(): Boolean = plannedPriceShare.signum() == 0 && bidShare.signum() == 0

    /**
     * 투찰을 큰 사정률 구간으로 나눈다.
     *
     * @param companyCounts 같은 개찰에 참여한 모든 업체의 구간별 투찰 수. 크기는 구간 수와 같다.
     */
    fun rateBands(companyCounts: List<Int>): List<BidderPerformanceResult.RateBand> {
        val groups = bids.groupBy { bid -> BAND_EDGES.count { bid.mine.rate >= it } }
        return companyCounts.mapIndexed { index, companyCount ->
            val group = groups[index].orEmpty()
            BidderPerformanceResult.RateBand(
                fromRate = BAND_EDGES.getOrNull(index - 1),
                toRate = BAND_EDGES.getOrNull(index),
                bidCount = group.size,
                companyShare = (companyCount.toDouble() / companyCounts.sum()).rounded(SHARE_SCALE),
                averageMultiple = if (group.isEmpty()) null else group.expectation().roundedMultiple(),
                belowMinimumCount = group.count { it.mine.position == BidAmountPosition.BELOW_MINIMUM },
            )
        }
    }

    /** @return 많이 투찰한 발주기관. 수가 같으면 최근에 투찰한 곳이 먼저다. */
    fun agencies(): List<BidderPerformanceResult.Agency> =
        bids
            .asReversed()
            .groupBy { it.opening.agencyId }
            .values
            .sortedByDescending { it.size }
            .take(TOP_AGENCY_COUNT)
            .map { group ->
                BidderPerformanceResult.Agency(
                    agencyId = group.first().opening.agencyId,
                    agencyName = group.first().opening.agencyName,
                    bidCount = group.size,
                    firstPlaceCount = group.count { it.mine.isFirstPlace() },
                    averageMultiple = group.expectation().roundedMultiple(),
                )
            }

    private fun List<CalculatedBid>.expectation(): FirstPlaceExpectation =
        FirstPlaceExpectation.of(map { it.mine.toBid(it.opening.companyCount) })

    private fun BidStandingReadModel.toBid(companyCount: Int) =
        FirstPlaceExpectation.Bid(BidAmountOutcome(combinationCount, sameAmountCompanyCount), companyCount)

    private fun FirstPlaceExpectation.roundedMultiple(): BigDecimal = averageMultiple.rounded(MULTIPLE_SCALE)

    companion object {
        /** 투찰 사정률을 크게 나누는 비율(%) */
        val BAND_EDGES: List<BigDecimal> = listOf(BigDecimal(99), BigDecimal(100), BigDecimal(101))
        private const val TOP_AGENCY_COUNT = 5
        private const val COUNT_SCALE = 4
        private const val SHARE_SCALE = 6
        private const val MULTIPLE_SCALE = 2
    }
}

internal fun BidStandingReadModel.isFirstPlace(): Boolean = openingRank == 1

internal fun CalculatedBid.toBidResult() =
    BidderBidResult(
        bidNoticeId = opening.bidNoticeId,
        openedOn = opening.openedAt.toKoreanDate(),
        noticeName = opening.noticeName,
        plannedPriceRate = calculation.plannedPriceRate,
        bidRate = mine.rate,
        position = mine.position,
        openingRank = mine.openingRank,
        forecast =
            calculation.forecast?.let {
                BidderBidResult.Forecast(it.rate, it.position, it.openingRank, it.sameAmountCompanyCount)
            },
    )

/** 크기 순서로 한가운데에 있는 값이다. 짝수 개면 가운데 두 값 중 큰 값이다. 한 개 이상이어야 한다. */
internal fun <T : Comparable<T>> List<T>.median(): T = sorted()[size / 2]

internal fun Double.rounded(scale: Int): BigDecimal = toBigDecimal().setScale(scale, RoundingMode.HALF_UP)

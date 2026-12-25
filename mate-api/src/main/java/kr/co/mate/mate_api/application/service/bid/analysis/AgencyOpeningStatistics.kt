package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyBiddersReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.AgencyOpeningReadModel
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceTendency
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceZones
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/**
 * 한 발주기관의 개찰을 모아 예정가격과 참여 업체의 특징을 셈한다.
 *
 * @param openings 다시 계산할 수 있던 개찰을 오래된 것부터. 한 건 이상이어야 한다.
 */
internal class AgencyOpeningStatistics(
    private val openings: List<AgencyOpeningReadModel>,
) {
    private val rates = openings.map { it.plannedPriceRate }
    private val reservePriceRanges = openings.mapNotNull { it.reservePriceRange }

    /** @param bidders 같은 개찰에 참여한 업체 */
    fun summary(bidders: AgencyBiddersReadModel) =
        AgencyAnalysisResult.Summary(
            openingCount = openings.size,
            medianCompanyCount = openings.map { it.companyCount }.median(),
            averageRate = rates.averageRate(),
            medianRate = rates.median(),
            recentAverageRate = rates.takeLast(RECENT_COUNT).takeIf { it.size == RECENT_COUNT }?.averageRate(),
            reservePriceRange =
                reservePriceRanges
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key,
            drawVerdict = drawVerdict(),
            newcomerShare = shareOf(bidders.bidderCount, bidders.bidCount),
            repeatedWinnerShare = shareOf(bidders.repeatedFirstPlaceCount, bidders.firstPlaceCount),
        )

    /**
     * 업체가 넉넉히 참여한 개찰만 본다. 참여가 적은 공고는 예정가격이 높게 뽑히면 모두 하한선 아래가 돼 유찰되고 개찰 결과에서
     * 빠지므로, 남은 개찰만 모으면 추첨이 공정해도 낮은 쪽으로 치우쳐 보인다.
     */
    private fun drawVerdict(): PlannedPriceTendency =
        PlannedPriceTendency.of(
            openings.filter { it.companyCount >= CROWDED_COMPANY_COUNT }.mapNotNull { opening ->
                opening.reservePriceRange?.let { PlannedPriceDistribution.of(it).probabilityAtMost(opening.plannedPriceRate.toDouble()) }
            },
        )

    /**
     * 추첨 확률, 실제 예정가격, 업체의 투찰을 같은 0.1%p 구간으로 나눈다. 범위 밖에 넣은 투찰은 담지 않지만 비율의 분모에는 넣는다.
     *
     * @param countBids 투찰을 [ZONE_EDGES]로 나눠 센다. 맨 앞과 맨 뒤는 구간 밖의 투찰이다. 분포를 만들 수 있을 때만 부른다.
     * @return 예정가격이 나올 수 있는 구간과 실제로 나온 구간을 모두 담은 이어진 구간. 예비가격 범위를 하나도 모르면 빈 목록
     */
    fun zones(countBids: () -> List<Int>): List<AgencyAnalysisResult.RateZone> {
        // ±3%에서 나올 수 있는 구간에는 ±2%의 구간이 모두 들어 있다.
        val widestRange = reservePriceRanges.maxOrNull() ?: return emptyList()
        val bidCounts = countBids()
        val openingCounts = rates.groupingBy(PlannedPriceZones::startOf).eachCount()
        val expectedShares = PlannedPriceZones.plannedPriceShares(reservePriceRanges)
        val shown = PlannedPriceZones.possibleStarts(widestRange) + openingCounts.keys
        val shownStarts = shown.min()..shown.max()
        return PlannedPriceZones.STARTS
            .mapIndexed { index, from ->
                AgencyAnalysisResult.RateZone(
                    fromRate = from,
                    openingCount = openingCounts[from] ?: 0,
                    expectedShare = expectedShares[index].rounded(SHARE_SCALE),
                    companyShare = shareOf(bidCounts[index + 1], bidCounts.sum()),
                )
            }.filter { it.fromRate in shownStarts }
    }

    fun history(): List<AgencyAnalysisResult.Opening> =
        openings.takeLast(HISTORY_SIZE).map {
            AgencyAnalysisResult.Opening(
                bidNoticeId = it.bidNoticeId,
                openedOn = it.openedAt.toKoreanDate(),
                noticeName = it.noticeName,
                plannedPriceRate = it.plannedPriceRate,
                firstPlaceRate = it.firstPlaceRate,
                companyCount = it.companyCount,
            )
        }

    fun months(): List<AgencyAnalysisResult.Month> =
        openings.groupBy { YearMonth.from(it.openedAt.toKoreanDate()) }.map { (month, group) ->
            val monthRates = group.map { it.plannedPriceRate }
            AgencyAnalysisResult.Month(
                month = month,
                openingCount = group.size,
                averageRate = monthRates.averageRate(),
                lowestRate = monthRates.min(),
                highestRate = monthRates.max(),
                medianCompanyCount = group.map { it.companyCount }.median(),
            )
        }

    /** @return 예비가격 1번부터 15번까지 번호마다 뽑힌 횟수 */
    fun numbers(): List<AgencyAnalysisResult.DrawnNumber> {
        val drawnCounts = openings.flatMap { it.drawnNumbers }.groupingBy { it }.eachCount()
        return (1..ReservePriceDraw.RESERVE_PRICE_COUNT).map { AgencyAnalysisResult.DrawnNumber(it, drawnCounts[it] ?: 0) }
    }

    fun gaps(): List<AgencyAnalysisResult.FirstPlaceGap> =
        openings
            .mapNotNull { opening -> opening.firstPlaceRate?.let { opening.companyCount to it - opening.plannedPriceRate } }
            .groupBy({ (companyCount) -> GAP_STARTS.last { companyCount >= it } }, { (_, gap) -> gap })
            .toSortedMap()
            .map { (from, gaps) ->
                AgencyAnalysisResult.FirstPlaceGap(
                    fromCompanyCount = from,
                    toCompanyCount = GAP_STARTS.firstOrNull { it > from }?.minus(1),
                    openingCount = gaps.size,
                    medianGap = gaps.median(),
                )
            }

    private fun List<BigDecimal>.averageRate(): BigDecimal = sumOf { it }.divide(size.toBigDecimal(), RATE_SCALE, RoundingMode.HALF_UP)

    /** 전체가 0이면 0이다. */
    private fun shareOf(
        count: Int,
        total: Int,
    ): BigDecimal = (count.toDouble() / maxOf(total, 1)).rounded(SHARE_SCALE)

    companion object {
        /** 투찰을 [PlannedPriceZones.STARTS]의 구간으로 나누는 비율(%) */
        val ZONE_EDGES: List<BigDecimal> = PlannedPriceZones.STARTS + (PlannedPriceZones.STARTS.last() + PlannedPriceZones.WIDTH)
        private const val HISTORY_SIZE = 100
        private const val RECENT_COUNT = 20

        /** 실제 개찰에서 이보다 많이 참여하면 예정가격의 평균이 추첨 분포와 같았다. */
        private const val CROWDED_COMPANY_COUNT = 21
        private const val RATE_SCALE = 4
        private const val SHARE_SCALE = 6

        /** 참여 업체 수를 나누는 묶음의 가장 적은 수 */
        private val GAP_STARTS = listOf(1, 51, 101, 201)
    }
}

package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidCompetitionResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidRateZoneResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.domain.bidanalysis.BidAmountOutcome
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningCalculation
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 계산할 수 있다고 확인된 회차 하나에서 업체별 결과와 사정률 분포를 만든다.
 *
 * @param rule 기초금액, 낙찰하한율, A값, 순공사원가
 * @param draw 이 회차의 예비가격 추첨
 * @param plannedPrice 실제로 정해진 예정가격(원)
 * @param competitors 투찰금액이 있고 가격으로 겨룬 업체. 한 곳 이상이어야 한다.
 */
internal class BidOpeningAnalysis(
    private val rule: BidOpeningRule,
    draw: ReservePriceDraw,
    private val plannedPrice: BigDecimal,
    private val competitors: List<Participant>,
) {
    private val calculation = BidOpeningCalculation(rule, draw, competitors.mapNotNull { it.bidAmount })
    private val minimumAmount = calculation.minimumAmountOf(plannedPrice)

    /** 개찰 순위 순서로 세운 업체. 순위가 없는 업체는 탈락선에 가까운 순서로 뒤에 온다. */
    private val companiesByRank: List<BidOpeningCompanyResult> = rankCompanies()

    /** 계산한 1순위. 탈락선 이상, 예정가격 이하에서 가장 낮은 금액을 냈다. 같은 금액이면 개찰 순위가 앞선 업체다. */
    private val firstPlace = companiesByRank.filter { it.position == BidAmountPosition.ELIGIBLE }.minByOrNull { it.bidAmount }

    /**
     * 계산한 1순위가 나라장터가 발표한 1순위와 같은지 확인한다.
     *
     * @param announced 나라장터가 1순위로 발표한 업체. 같은 금액을 냈으면 여러 곳일 수 있다.
     * @return 발표된 업체가 모두 계산에 들어 있고 금액이 계산한 1순위와 같으면 true. 양쪽 모두 1순위가 없어도 true다.
     */
    fun matchesOpeningResult(announced: List<Participant>): Boolean {
        val calculated = firstPlace?.bidAmount ?: return announced.isEmpty()
        return announced.isNotEmpty() && announced.all { it in competitors && it.bidAmount?.compareTo(calculated) == 0 }
    }

    /**
     * 업체 전체의 결과를 한데 모은다.
     *
     * @return 탈락선, 1순위 업체, 1순위 확률이 가장 높은 업체와 사정률 구간별 분포
     */
    fun competition(): BidCompetitionResult {
        val plannedZones = calculation.outcomes.groupBy { calculation.priceRateOf(it.candidate.price).zone() }
        val companyZones = companiesByRank.groupingBy { it.bidRate.zone() }.eachCount()
        val firstPlaceZones =
            calculation.outcomes
                .filter { it.firstPlaceAmount != null }
                .groupBy { calculation.bidRateOf(requireNotNull(it.firstPlaceAmount)).zone() }
        val zones = plannedZones.keys.min()..plannedZones.keys.max()
        return BidCompetitionResult(
            baseAmount = rule.baseAmount,
            plannedPrice = plannedPrice,
            plannedPriceRate = calculation.priceRateOf(plannedPrice),
            lowerLimitRate = rule.lowerLimitRate,
            aValue = rule.aValue,
            minimumAmount = minimumAmount,
            companyCount = companiesByRank.size,
            belowMinimumCompanyCount = companiesByRank.count { it.position == BidAmountPosition.BELOW_MINIMUM },
            firstPlace = firstPlace,
            mostFavorable =
                companiesByRank.maxWith(compareBy(BidAmountOutcome.BY_FIRST_PLACE_PROBABILITY) { calculation.outcomeOf(it.bidAmount) }),
            rateZones =
                zones.map { zone ->
                    BidRateZoneResult(
                        fromRate = BigDecimal.valueOf(zone.toLong(), 1),
                        plannedPriceCombinationCount = plannedZones[zone].orEmpty().sumOf { it.candidate.combinationCount },
                        companyCount = companyZones[zone] ?: 0,
                        firstPlaceCombinationCount = firstPlaceZones[zone].orEmpty().sumOf { it.candidate.combinationCount },
                    )
                },
            companyCountBelowZones = companyZones.filterKeys { it < zones.first }.values.sum(),
            companyCountAboveZones = companyZones.filterKeys { it > zones.last }.values.sum(),
        )
    }

    private fun rankCompanies(): List<BidOpeningCompanyResult> {
        val companies = competitors.map { it.toCompany() }
        val (belowMinimum, others) = companies.partition { it.position == BidAmountPosition.BELOW_MINIMUM }
        return others.sortedWith(compareBy(nullsLast()) { it.openingRank }) +
            belowMinimum.sortedByDescending { it.bidAmount }.mapIndexed { index, company -> company.copy(belowMinimumOrder = index + 1) }
    }

    private fun Participant.toCompany(): BidOpeningCompanyResult {
        val amount = requireNotNull(bidAmount)
        val outcome = calculation.outcomeOf(amount)
        return BidOpeningCompanyResult(
            openingRank = openingRank,
            companyName = companyName,
            ceoName = ceoName,
            bidAmount = amount,
            bidRate = calculation.bidRateOf(amount),
            position =
                when {
                    amount < minimumAmount.amount -> BidAmountPosition.BELOW_MINIMUM
                    amount > plannedPrice -> BidAmountPosition.ABOVE_PLANNED_PRICE
                    else -> BidAmountPosition.ELIGIBLE
                },
            belowMinimumOrder = null,
            combinationCount = outcome.combinationCount,
            sameAmountCompanyCount = outcome.sameAmountCompanyCount,
            firstPlaceProbability = outcome.firstPlaceProbability,
            averageMultiple = outcome.averageMultiple(companyCount = competitors.size),
            resultRemark = resultRemark,
        )
    }

    /** 0.1%p 구간의 번호. 화면에 보이는 소수 넷째 자리 비율로 정해 99.9000은 99.9 구간에 든다. 잘못 입력한 큰 금액은 끝 번호로 모은다. */
    private fun BigDecimal.zone(): Int = movePointRight(1).setScale(0, RoundingMode.FLOOR).min(Int.MAX_VALUE.toBigDecimal()).toInt()
}

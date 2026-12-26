package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidCompetitionResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanySort
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderRowResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPlannedPriceResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidRateZoneResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidReservePriceDrawResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidReservePriceResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.ReservePrice
import kr.co.mate.mate_api.domain.bidanalysis.AnnouncedDraw
import kr.co.mate.mate_api.domain.bidanalysis.BidAmountOutcome
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningCalculation
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceOutcome
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 계산할 수 있다고 확인된 회차 하나에서 업체별 결과와 사정률 분포를 만든다.
 *
 * @param rule 기초금액, 낙찰하한율, A값, 순공사원가
 * @param reservePrices 번호 순서대로 놓은 예비가격 15개
 * @param plannedPrice 실제로 정해진 예정가격(원)
 * @param competitors 투찰금액이 있고 가격으로 겨룬 업체. 한 곳 이상이어야 한다.
 */
internal class BidOpeningAnalysis(
    val rule: BidOpeningRule,
    private val reservePrices: List<ReservePrice>,
    private val plannedPrice: BigDecimal,
    private val competitors: List<Participant>,
) {
    private val draw =
        ReservePriceDraw(
            reservePrices.map { it.price },
            AnnouncedDraw(plannedPrice, drawnNumbers = reservePrices.filter { it.isDrawn }.map { it.number }.toSet()),
        )
    private val calculation = BidOpeningCalculation(rule, draw, competitors.mapNotNull { it.bidAmount })
    private val minimumAmount = rule.minimumAmountOf(plannedPrice)

    /** 실제 예정가격이 기초금액의 몇 %인지 */
    val plannedPriceRate: BigDecimal = calculation.priceRateOf(plannedPrice)

    /** 개찰 순위 순서로 세운 참여 정보와 계산 결과. 순위가 없는 업체는 탈락선에 가까운 순서로 뒤에 온다. */
    private val standings: List<Pair<Participant, BidOpeningCompanyResult>> = rankCompanies()
    private val companiesByRank = standings.map { (_, company) -> company }

    private val byFirstPlaceProbability: Comparator<BidOpeningCompanyResult> =
        compareBy(BidAmountOutcome.BY_FIRST_PLACE_PROBABILITY) { calculation.outcomeOf(it.bidAmount) }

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
                .groupBy { calculation.bidRateOf(requireNotNull(it.firstPlaceAmount), plannedPrice).zone() }
        val zones = plannedZones.keys.min()..plannedZones.keys.max()
        return BidCompetitionResult(
            baseAmount = rule.baseAmount,
            plannedPrice = plannedPrice,
            plannedPriceRate = plannedPriceRate,
            lowerLimitRate = rule.lowerLimitRate,
            aValue = rule.aValue,
            minimumAmount = minimumAmount,
            companyCount = companiesByRank.size,
            belowMinimumCompanyCount = companiesByRank.count { it.position == BidAmountPosition.BELOW_MINIMUM },
            firstPlace = firstPlace,
            mostFavorable = companiesByRank.maxWith(byFirstPlaceProbability),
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

    /** @return 예비가격 15개와, 나올 수 있던 가격들 사이에서 실제 예정가격이 놓인 자리 */
    fun reservePriceDraw(): BidReservePriceDrawResult =
        BidReservePriceDrawResult(
            reservePrices =
                reservePrices.map {
                    BidReservePriceResult(
                        it.number,
                        it.price,
                        calculation.priceRateOf(it.price),
                        it.isDrawn,
                        it.drawCount,
                    )
                },
            averageRate = calculation.averageRateOf(reservePrices.map { it.price }),
            lowerCombinationCount = draw.candidates.filter { it.price < plannedPrice }.sumOf { it.combinationCount },
            sameCombinationCount = draw.actualCandidate?.combinationCount ?: 0,
            lowestRate = calculation.priceRateOf(draw.candidates.first().price),
            highestRate = calculation.priceRateOf(draw.candidates.last().price),
        )

    /**
     * 가격으로 겨룬 업체를 모두 정렬한다.
     *
     * @param sort 개찰 순위나 1순위 확률이 높은 순서. 확률이 같으면 개찰 순위가 앞선 업체가 먼저다.
     * @return 요청한 순서의 업체 전체
     */
    fun companies(sort: BidOpeningCompanySort): List<BidOpeningCompanyResult> =
        when (sort) {
            BidOpeningCompanySort.RANK -> companiesByRank
            BidOpeningCompanySort.PROBABILITY -> companiesByRank.sortedWith(byFirstPlaceProbability.reversed())
        }

    /**
     * 참여 정보와 계산 결과를 낮은 투찰금액부터 놓는다.
     *
     * @return 금액이 같으면 하한선 미달은 탈락선에서 먼 업체, 나머지는 개찰 순위가 앞선 업체가 먼저다.
     */
    fun standingsByAmount(): List<Pair<Participant, BidOpeningCompanyResult>> {
        val (belowMinimum, others) = standings.partition { (_, company) -> company.position == BidAmountPosition.BELOW_MINIMUM }
        return belowMinimum.asReversed() + others.sortedBy { (_, company) -> company.bidAmount }
    }

    /**
     * 사업자번호로 업체 한 곳의 결과를 찾는다.
     *
     * @param businessNumber 숫자 10자리 사업자번호
     * @return 참여하지 않았거나 서류 미제출처럼 가격으로 겨루지 않은 업체면 null
     */
    fun companyOf(businessNumber: String): BidOpeningCompanyResult? =
        standings.firstOrNull { (participant, _) -> participant.businessNumber == businessNumber }?.second

    /**
     * 사정률 구간 하나의 예정가격 후보와 업체를 낮은 금액부터 섞어 놓는다.
     *
     * @param fromRate 구간의 시작 비율(%)
     * @return 후보는 탈락선, 업체는 투찰금액 순서. 같은 금액이면 그 업체가 살아남으므로 후보가 먼저다.
     */
    fun ladder(fromRate: BigDecimal): List<BidOpeningLadderRowResult> {
        val zone = fromRate.zone()
        val plannedPrices =
            calculation.outcomes
                .filter { calculation.priceRateOf(it.candidate.price).zone() == zone }
                .map { it.minimumAmount to BidOpeningLadderRowResult.PlannedPrice(resultOf(it)) }
        val companies =
            companiesByRank
                .filter { it.bidRate.zone() == zone }
                .map { it.bidAmount to BidOpeningLadderRowResult.Company(it) }
        return (plannedPrices + companies).sortedBy { (amount, _) -> amount }.map { (_, row) -> row }
    }

    /**
     * 이 금액을 낸 업체가 계산에 들어 있는지 본다.
     *
     * @param amount 투찰금액(원)
     * @return 가격으로 겨룬 업체 중 한 곳이라도 이 금액을 냈으면 true
     */
    fun hasCompetitorAt(amount: BigDecimal): Boolean = competitors.any { it.bidAmount?.compareTo(amount) == 0 }

    /**
     * 다른 업체의 금액은 그대로 두고 한 업체가 이 금액을 냈다면 어땠을지 다시 계산한다.
     *
     * @param amount 바꿔 볼 투찰금액(원)
     * @param replacedAmount 그 업체가 실제로 낸 금액. 참여하지 않은 업체면 null이다.
     * @return 실제 예정가격에서의 자리와 1순위 확률
     */
    fun amountOutcome(
        amount: BigDecimal,
        replacedAmount: BigDecimal?,
    ): BidAmountOutcomeResult {
        val others = competitors.mapNotNull { it.bidAmount }.toMutableList()
        if (replacedAmount != null) others.removeAt(others.indexOfFirst { it.compareTo(replacedAmount) == 0 })
        val outcome = BidOpeningCalculation(rule, draw, others + amount).outcomeOf(amount)
        val position = positionOf(amount)
        val rivals = others.filter { positionOf(it) == position }
        return BidAmountOutcomeResult(
            bidAmount = amount,
            bidRate = calculation.bidRateOf(amount, plannedPrice),
            position = position,
            expectedRank = if (position == BidAmountPosition.ELIGIBLE) rivals.count { it < amount } + 1 else null,
            belowMinimumOrder = if (position == BidAmountPosition.BELOW_MINIMUM) rivals.count { it > amount } + 1 else null,
            combinationCount = outcome.combinationCount,
            sameAmountCompanyCount = outcome.sameAmountCompanyCount,
            firstPlaceProbability = outcome.firstPlaceProbability,
            averageMultiple = outcome.averageMultiple(companyCount = others.size + 1),
        )
    }

    /**
     * 예비가격 번호 네 개가 뽑혔을 때의 결과를 찾는다.
     *
     * @param numbers 1부터 15까지의 서로 다른 번호 네 개
     * @return 그 네 개의 예정가격과 1순위
     */
    fun drawOutcome(numbers: Set<Int>): BidPlannedPriceResult {
        val price = draw.plannedPriceOf(numbers)
        return resultOf(calculation.outcomes.first { it.candidate.price == price })
    }

    private fun resultOf(outcome: PlannedPriceOutcome): BidPlannedPriceResult {
        val firstPlaceCompanies = companiesByRank.filter { outcome.firstPlaceAmount?.compareTo(it.bidAmount) == 0 }
        return BidPlannedPriceResult(
            price = outcome.candidate.price,
            rate = calculation.priceRateOf(outcome.candidate.price),
            combinationCount = outcome.candidate.combinationCount,
            isActual = outcome.candidate == draw.actualCandidate,
            minimumAmount = outcome.minimumAmount,
            firstPlaceAmount = outcome.firstPlaceAmount,
            firstPlaceCompanyCount = firstPlaceCompanies.size,
            firstPlaceCompanyName = firstPlaceCompanies.singleOrNull()?.companyName,
        )
    }

    private fun rankCompanies(): List<Pair<Participant, BidOpeningCompanyResult>> {
        val (belowMinimum, others) =
            competitors.map { it to it.toCompany() }.partition { (_, company) -> company.position == BidAmountPosition.BELOW_MINIMUM }
        return others.sortedWith(compareBy(nullsLast()) { (_, company) -> company.openingRank }) +
            belowMinimum
                .sortedByDescending { (_, company) -> company.bidAmount }
                .mapIndexed { index, (participant, company) -> participant to company.copy(belowMinimumOrder = index + 1) }
    }

    private fun Participant.toCompany(): BidOpeningCompanyResult {
        val amount = requireNotNull(bidAmount)
        val outcome = calculation.outcomeOf(amount)
        return BidOpeningCompanyResult(
            openingRank = openingRank,
            bidderId = bidderId,
            companyName = companyName,
            ceoName = ceoName,
            bidAmount = amount,
            bidRate = calculation.bidRateOf(amount, plannedPrice),
            position = positionOf(amount),
            belowMinimumOrder = null,
            combinationCount = outcome.combinationCount,
            sameAmountCompanyCount = outcome.sameAmountCompanyCount,
            firstPlaceProbability = outcome.firstPlaceProbability,
            averageMultiple = outcome.averageMultiple(companyCount = competitors.size),
            resultRemark = resultRemark,
        )
    }

    private fun positionOf(amount: BigDecimal): BidAmountPosition =
        when {
            amount < minimumAmount.amount -> BidAmountPosition.BELOW_MINIMUM
            amount > plannedPrice -> BidAmountPosition.ABOVE_PLANNED_PRICE
            else -> BidAmountPosition.ELIGIBLE
        }

    /** 0.1%p 구간의 번호. 화면에 보이는 소수 넷째 자리 비율로 정해 99.9000은 99.9 구간에 든다. 잘못 입력한 큰 금액은 끝 번호로 모은다. */
    private fun BigDecimal.zone(): Int = movePointRight(1).setScale(0, RoundingMode.FLOOR).min(Int.MAX_VALUE.toBigDecimal()).toInt()
}

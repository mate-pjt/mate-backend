package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastReadPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.domain.bidanalysis.PlannedPriceDistribution
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceRangePolicy
import kr.co.mate.mate_api.domain.bidanalysis.forecast.PersonalRateOffset
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime

/** 예측한 확률과 비율을 알려 줄 때의 소수 자릿수 */
internal const val PROBABILITY_SCALE = 6
private const val MULTIPLE_SCALE = 2

/** 저장한 예측이 지금 공고의 조건과 맞는지 보고, 투찰금액까지 계산할 수 있는 예측을 고른다. */
@Component
class BidForecastReader(
    private val forecasts: BidForecastReadPort,
    private val conditions: BidPriceConditionReader,
    private val memberships: CompanyMembershipQueryPort,
    private val clock: Clock,
) {
    /**
     * 한 계정에 보여 줄 예측을 읽는다.
     *
     * @param accountId 로그인한 계정 ID
     * @param bidNoticeIds 공고 ID. 비어 있으면 아무것도 읽지 않는다.
     * @return 공고 ID마다의 예측이나 보여 줄 수 없는 이유. 없거나 지워진 공고는 빠진다.
     */
    internal fun findAll(
        accountId: Long,
        bidNoticeIds: Collection<Long>,
    ): Map<Long, BidForecastReading> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val owner = memberships.findActiveByAccountId(accountId)?.let { "company-${it.companyId}" } ?: "account-$accountId"
        val stored = forecasts.findAll(bidNoticeIds)
        return conditions.findAll(bidNoticeIds).mapValues { (id, notice) -> notice.toReading(stored[id], PersonalRateOffset.of(owner, id)) }
    }

    private fun BidPriceConditions.toReading(
        stored: BidForecastReadModel?,
        offset: BigDecimal,
    ): BidForecastReading {
        val rule = rule()
        val notEnough = BidForecastReading.Unavailable(BidForecastStatus.NOT_ENOUGH_OPENINGS)
        val range = ReservePriceRangePolicy.of(result.reservePriceRangeBeginRate, result.reservePriceRangeEndRate)
        val isRangePublished = result.reservePriceRangeBeginRate != null && result.reservePriceRangeEndRate != null
        return when {
            !usesReservePrices -> BidForecastReading.Unavailable(BidForecastStatus.RESERVE_PRICE_NOT_USED)
            result.lowerLimitRate == null -> BidForecastReading.Unavailable(BidForecastStatus.LOWER_LIMIT_MISSING)
            rule == null || !isRangePublished -> notYet(BidForecastStatus.BASE_AMOUNT_MISSING)
            range == null || !rule.isRankedByRate(result.businessType) -> notEnough
            stored == null || stored.reservePriceRange != range -> notYet(BidForecastStatus.PREPARING)
            !stored.forecast.isReliable -> notEnough
            else -> BidForecastReading.Available(rule, stored, offset)
        }
    }

    /** 투찰이 끝나기 전에만 기다리면 생길 수 있다. 예측은 투찰할 수 있는 공고에만 만든다. */
    private fun BidPriceConditions.notYet(reason: BidForecastStatus): BidForecastReading =
        BidForecastReading.Unavailable(if (closesAt?.isAfter(OffsetDateTime.now(clock)) == true) reason else BidForecastStatus.BID_CLOSED)
}

/** 공고 하나의 예측이나, 보여 줄 수 없는 이유다. */
internal sealed interface BidForecastReading {
    class Available(
        val rule: BidOpeningRule,
        val stored: BidForecastReadModel,
        private val offset: BigDecimal,
    ) : BidForecastReading {
        /** 예정가격이 어디에서 정해질지의 분포 */
        val distribution: PlannedPriceDistribution = PlannedPriceDistribution.of(stored.reservePriceRange)

        /** 이 계정에 알려 줄 사정률(%) */
        val recommendedRate: BigDecimal = personalRate(stored.forecast.recommendedRate)

        /** @return 이 계정에 추천하는 투찰 */
        fun recommendedBid(): BidForecastResult.Bid = bidAt(recommendedRate, stored.forecast.firstPlaceProbability)

        /** @return 예측한 칸의 가운데 사정률을 이 계정의 폭만큼 옮긴 값 */
        fun personalRate(center: Double): BigDecimal = center.rounded(offset.scale()) + offset

        /** @return [rate]로 투찰할 때의 금액과 확률 */
        fun bidAt(
            rate: BigDecimal,
            firstPlaceProbability: Double,
        ): BidForecastResult.Bid {
            val bidAmount = rule.bidAmountAt(rate)
            return BidForecastResult.Bid(
                rate = rate,
                bidAmount = bidAmount,
                firstPlaceProbability = firstPlaceProbability.rounded(PROBABILITY_SCALE),
                averageMultiple = (firstPlaceProbability / stored.forecast.averageProbability).rounded(MULTIPLE_SCALE),
                belowMinimumProbability = rule.belowMinimumProbability(bidAmount, distribution).rounded(PROBABILITY_SCALE),
            )
        }
    }

    class Unavailable(
        val status: BidForecastStatus,
    ) : BidForecastReading
}

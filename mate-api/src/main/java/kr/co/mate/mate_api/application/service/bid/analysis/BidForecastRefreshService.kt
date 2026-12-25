package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshUseCase
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastNoticeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceRangePolicy
import kr.co.mate.mate_api.domain.bidanalysis.forecast.BidForecastCase
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecastModel
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecastTrainer
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 계산해 둔 개찰을 하루에 한 번 배우고, 배운 모델로 새 공고의 예측을 만든다. */
@Service
class BidForecastRefreshService(
    private val source: BidForecastSourcePort,
    private val store: BidForecastStorePort,
    private val openings: BidOpeningAnalysisStorePort,
    private val conditions: BidPriceConditionReader,
    private val clock: Clock,
) : BidForecastRefreshUseCase {
    /** 저장하지 않으므로 서버를 다시 켜면 처음부터 배운다. 개찰이 모자라 만들지 못했으면 model이 null이다. */
    private class Trained(
        val at: OffsetDateTime,
        val model: RateForecastModel?,
        val backtestCount: Int,
    )

    @Volatile
    private var trained: Trained? = null

    override fun refresh(): BidForecastRefreshResult {
        val now = OffsetDateTime.now(clock)
        val isOld = trained?.let { it.at <= now.minusDays(TRAINED_DAYS) } ?: true
        val fresh = if (isOld && !isAnalyzingPastOpenings(now)) train(now).also { trained = it } else null
        return BidForecastRefreshResult(
            backtestCount = fresh?.backtestCount ?: 0,
            forecastCount = trained?.let { forecastOpenNotices(it, now) } ?: 0,
        )
    }

    /** 처음 배포한 뒤 지난 개찰을 계산하는 동안에는 기다린다. 이때 배우면 모자란 자료로 만든 예측이 끝난 공고에 그대로 남는다. */
    private fun isAnalyzingPastOpenings(now: OffsetDateTime): Boolean = openings.findDue(now, MAX_WAITING).size == MAX_WAITING

    private fun train(now: OffsetDateTime): Trained {
        val trainer = RateForecastTrainer()
        var backtestCount = 0
        var page = source.findOpenings(now.minusDays(LEARNED_DAYS), after = null, PAGE_SIZE)
        while (page.isNotEmpty()) {
            // 재입찰까지 열린 공고는 개찰이 여럿이다. 저장할 때처럼 처음 열린 개찰의 예측만 남긴다.
            val backtests = page.mapNotNull { trainer.learn(it, now) }.distinctBy { it.bidNoticeId }
            store.saveAll(backtests)
            backtestCount += backtests.size
            page = if (page.size < PAGE_SIZE) emptyList() else source.findOpenings(now.minusDays(LEARNED_DAYS), page.last(), PAGE_SIZE)
        }
        return Trained(now, trainer.finish(now.toInstant()), backtestCount)
    }

    /** @return 예측을 채울 공고면, 이 개찰 전까지의 자료로 만든 예측. 추첨마다 1순위를 가리는 규칙이 다른 개찰은 배우지도 않는다. */
    private fun RateForecastTrainer.learn(
        opening: ForecastOpeningReadModel,
        now: OffsetDateTime,
    ): BidForecastSaveCommand? {
        val rule = BidOpeningRule(opening.baseAmount, opening.lowerLimitRate, opening.aValue, opening.pureConstructionCost)
        if (!rule.isRankedByRate(opening.bidType)) return null
        val case = opening.notice.toCase(opening.bidType, opening.reservePriceRange, rule)
        val forecast = learn(opening.openedAt.toInstant(), case, opening.bidRates)
        if (forecast == null || !opening.needsForecast) return null
        return BidForecastSaveCommand(opening.notice.bidNoticeId, isBacktest = true, case.reservePriceRange, forecast, now)
    }

    private fun forecastOpenNotices(
        trained: Trained,
        now: OffsetDateTime,
    ): Int {
        val model = trained.model ?: return 0
        return source.findDueNotices(now, generatedBefore = trained.at).chunked(PAGE_SIZE).sumOf { forecast(model, it) }
    }

    private fun forecast(
        model: RateForecastModel,
        notices: List<ForecastNoticeReadModel>,
    ): Int {
        // 배우는 데 몇 분이 걸린다. 그 사이에 투찰이 끝난 공고를 고치지 않도록 시각을 다시 본다.
        val now = OffsetDateTime.now(clock)
        val conditionsByNotice = conditions.findAll(notices.map { it.bidNoticeId }).filterValues { it.isOpenAt(now) }
        val forecasts =
            notices.mapNotNull { notice ->
                val case = conditionsByNotice[notice.bidNoticeId]?.let { caseOf(notice, it) } ?: return@mapNotNull null
                model.forecast(case)?.let {
                    BidForecastSaveCommand(notice.bidNoticeId, isBacktest = false, case.reservePriceRange, it, now)
                }
            }
        store.saveAll(forecasts)
        return forecasts.size
    }

    /** @return 분류마다 기초금액이 다르거나 예비가격 범위가 드문 공고처럼 예측할 수 없으면 null */
    private fun caseOf(
        notice: ForecastNoticeReadModel,
        conditions: BidPriceConditions,
    ): BidForecastCase? {
        val result = conditions.result
        val range = ReservePriceRangePolicy.of(result.reservePriceRangeBeginRate, result.reservePriceRangeEndRate) ?: return null
        val rule = conditions.rule()?.takeIf { it.isRankedByRate(result.businessType) } ?: return null
        return notice.toCase(result.businessType, range, rule)
    }

    private fun ForecastNoticeReadModel.toCase(
        bidType: BidType,
        reservePriceRange: Int,
        rule: BidOpeningRule,
    ) = BidForecastCase(
        bidType = bidType,
        reservePriceRange = reservePriceRange,
        lowerLimitRate = rule.lowerLimitRate.toDouble(),
        successfulBidMethod = successfulBidMethod,
        orderingRegionId = orderingRegionId,
        isLocalRestricted = isLocalRestricted,
        industries = industries,
        regions = regions,
        baseAmount = rule.baseAmount.toDouble(),
        hasAValue = rule.aValue.signum() > 0,
    )

    private companion object {
        const val PAGE_SIZE = 500
        const val TRAINED_DAYS = 1L

        /** 발주 방식과 업체의 투찰 습관은 바뀌므로 반년보다 오래된 개찰은 배우지 않는다. */
        const val LEARNED_DAYS = 180L

        /** 평소에는 새 개찰이 몇 분 안에 계산되어 이만큼 쌓이지 않는다. */
        const val MAX_WAITING = 500
    }
}

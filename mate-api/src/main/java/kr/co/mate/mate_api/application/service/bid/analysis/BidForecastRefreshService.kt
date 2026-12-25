package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshUseCase
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.forecast.BidForecastCase
import kr.co.mate.mate_api.domain.bidanalysis.forecast.RateForecastTrainer
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 계산해 둔 개찰을 하루에 한 번 배우며, 끝난 개찰마다 그 전까지의 자료로 만든 예측을 남긴다. */
@Service
class BidForecastRefreshService(
    private val source: BidForecastSourcePort,
    private val store: BidForecastStorePort,
    private val openings: BidOpeningAnalysisStorePort,
    private val clock: Clock,
) : BidForecastRefreshUseCase {
    /** 저장하지 않으므로 서버를 다시 켜면 처음부터 배운다. */
    @Volatile
    private var trainedAt: OffsetDateTime? = null

    override fun refresh(): Int {
        val now = OffsetDateTime.now(clock)
        val isOld = trainedAt?.let { it <= now.minusDays(TRAINED_DAYS) } ?: true
        if (!isOld || isAnalyzingPastOpenings(now)) return 0
        return train(now).also { trainedAt = now }
    }

    /**
     * 처음 배포한 뒤 지난 개찰을 계산하는 동안에는 빠진 개찰이 많다. 이때 배우면 모자란 자료로 만든 예측이 끝난 공고에 그대로 남으므로
     * 기다린다.
     */
    private fun isAnalyzingPastOpenings(now: OffsetDateTime): Boolean = openings.findDue(now, MAX_WAITING).size == MAX_WAITING

    /** @return 채운 예측 수 */
    private fun train(now: OffsetDateTime): Int {
        val trainer = RateForecastTrainer()
        var forecastCount = 0
        var page = source.findOpenings(now.minusDays(LEARNED_DAYS), after = null, PAGE_SIZE)
        while (page.isNotEmpty()) {
            // 재입찰까지 열린 공고는 개찰이 여럿이다. 저장할 때처럼 처음 열린 개찰의 예측만 남긴다.
            val forecasts = page.mapNotNull { trainer.learn(it, now) }.distinctBy { it.bidNoticeId }
            store.saveAll(forecasts)
            forecastCount += forecasts.size
            page = if (page.size < PAGE_SIZE) emptyList() else source.findOpenings(now.minusDays(LEARNED_DAYS), page.last(), PAGE_SIZE)
        }
        return forecastCount
    }

    /** @return 예측을 채울 공고면, 이 개찰 전까지의 자료로 만든 예측 */
    private fun RateForecastTrainer.learn(
        opening: ForecastOpeningReadModel,
        now: OffsetDateTime,
    ): BidForecastSaveCommand? {
        val case = opening.toCase()
        val forecast = learn(opening.openedAt.toInstant(), case, opening.bidRates)
        if (forecast == null || !opening.needsForecast) return null
        return BidForecastSaveCommand(opening.notice.bidNoticeId, case.reservePriceRange, forecast, now)
    }

    private fun ForecastOpeningReadModel.toCase() =
        BidForecastCase(
            bidType = bidType,
            reservePriceRange = reservePriceRange,
            lowerLimitRate = lowerLimitRate.toDouble(),
            successfulBidMethod = notice.successfulBidMethod,
            orderingRegionId = notice.orderingRegionId,
            isLocalRestricted = notice.isLocalRestricted,
            industries = notice.industries,
            regions = notice.regions,
            baseAmount = baseAmount.toDouble(),
            hasAValue = aValue.signum() > 0,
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

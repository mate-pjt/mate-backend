package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 새로 기초금액이 공개된 공고의 AI 투찰가를 10분마다 만든다. */
@Component
class BidForecastRefreshScheduler(
    private val useCase: BidForecastRefreshUseCase,
) {
    /** 여러 서버 중 한 곳만 실행한다. 실패하면 전에 만든 예측이 남아 있으므로 기록만 남기고 다음 차례에 다시 한다. */
    @Scheduled(fixedDelayString = "\${mate.bid-forecast.fixed-delay:10m}", initialDelayString = "\${mate.bid-forecast.initial-delay:3m}")
    @SchedulerLock(
        name = "bidForecastRefreshLock",
        lockAtLeastFor = "\${mate.bid-forecast.lock-at-least-for:1m}",
        lockAtMostFor = "\${mate.bid-forecast.lock-at-most-for:1h}",
    )
    fun refresh() {
        try {
            val (backtestCount, forecastCount) = useCase.refresh()
            val message = "AI 투찰가를 만들었습니다. forecastCount=$forecastCount, backtestCount=$backtestCount"
            if (backtestCount + forecastCount > 0) AppLog.info(log, "BID_FORECAST_REFRESHED", message)
        } catch (exception: RuntimeException) {
            AppLog.error(log, "BID_FORECAST_REFRESH_FAILED", "AI 투찰가 scheduler가 실패했습니다.", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidForecastRefreshScheduler::class.java)
    }
}

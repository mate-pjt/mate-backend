package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScoringUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 새로 계산한 개찰에 AI 투찰가를 넣어 본 결과를 개찰 계산과 같은 간격으로 한 묶음씩 채운다. */
@Component
class BidForecastScoringScheduler(
    private val useCase: BidForecastScoringUseCase,
) {
    /** 여러 서버 중 한 곳만 실행한다. 찾기나 저장소 연결이 실패하면 기록만 남기고 다음 차례에 다시 한다. */
    @Scheduled(fixedDelayString = "\${mate.bid-forecast-scoring.fixed-delay:10m}")
    @SchedulerLock(
        name = "bidForecastScoringLock",
        lockAtLeastFor = "\${mate.bid-forecast-scoring.lock-at-least-for:10s}",
        lockAtMostFor = "\${mate.bid-forecast-scoring.lock-at-most-for:30m}",
    )
    fun score() {
        try {
            val savedCount = useCase.scoreDue()
            if (savedCount > 0) {
                AppLog.info(log, "BID_FORECAST_SCORED", "AI 투찰가를 넣어 본 결과를 저장했습니다. count=$savedCount")
            }
        } catch (exception: RuntimeException) {
            AppLog.error(log, "BID_FORECAST_SCORING_RUN_FAILED", "AI 투찰가 채점 scheduler가 실패했습니다.", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidForecastScoringScheduler::class.java)
    }
}

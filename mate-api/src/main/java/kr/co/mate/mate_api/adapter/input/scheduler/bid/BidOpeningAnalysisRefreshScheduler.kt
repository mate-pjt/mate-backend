package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisRefreshUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 끝난 개찰의 계산 결과를 10분마다 한 묶음씩 채운다. 계산할 개찰을 찾을 때 개찰 결과를 모두 훑으므로 더 자주 돌리지 않는다. */
@Component
class BidOpeningAnalysisRefreshScheduler(
    private val useCase: BidOpeningAnalysisRefreshUseCase,
) {
    /** 여러 서버 중 한 곳만 실행한다. 찾기나 저장소 연결이 실패하면 기록만 남기고 다음 차례에 다시 한다. */
    @Scheduled(fixedDelayString = "\${mate.bid-opening-analysis.fixed-delay:10m}")
    @SchedulerLock(
        name = "bidOpeningAnalysisRefreshLock",
        lockAtLeastFor = "\${mate.bid-opening-analysis.lock-at-least-for:10s}",
        lockAtMostFor = "\${mate.bid-opening-analysis.lock-at-most-for:30m}",
    )
    fun refresh() {
        try {
            val savedCount = useCase.refreshDue()
            if (savedCount > 0) {
                AppLog.info(log, "BID_OPENING_ANALYSIS_REFRESHED", "개찰 계산 결과를 저장했습니다. count=$savedCount")
            }
        } catch (exception: RuntimeException) {
            AppLog.error(log, "BID_OPENING_ANALYSIS_REFRESH_FAILED", "개찰 계산 scheduler가 실패했습니다.", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidOpeningAnalysisRefreshScheduler::class.java)
    }
}

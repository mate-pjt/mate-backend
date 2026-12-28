package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 업체 순위를 여섯 시간마다 정한 시각(한국 시각)에 다시 만든다.
 *
 * 지난 개찰을 모두 읽는 무거운 일이라, 서버를 켠 직후의 다른 일과 겹치지 않게 켠 시각과 상관없이 돈다.
 */
@Component
class BidderRankingRefreshScheduler(
    private val useCase: BidderRankingUseCase,
) {
    /** 여러 서버 중 한 곳만 실행한다. 실패하면 이전 순위가 남아 있으므로 기록만 남기고 다음 차례에 다시 만든다. */
    @Scheduled(cron = "\${mate.bidder-ranking.cron:0 40 5,11,17,23 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(
        name = "bidderRankingRefreshLock",
        lockAtLeastFor = "\${mate.bidder-ranking.lock-at-least-for:1m}",
        lockAtMostFor = "\${mate.bidder-ranking.lock-at-most-for:1h}",
    )
    fun refresh() {
        try {
            useCase.refresh()
            AppLog.info(log, "BIDDER_RANKING_REFRESHED", "업체 순위를 다시 만들었습니다.")
        } catch (exception: RuntimeException) {
            AppLog.error(log, "BIDDER_RANKING_REFRESH_FAILED", "업체 순위 scheduler가 실패했습니다.", exception)
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(BidderRankingRefreshScheduler::class.java)
    }
}

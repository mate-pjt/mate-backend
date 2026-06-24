package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeSyncUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime

@Component
class BidNoticeSyncScheduler(
    private val bidNoticeSyncUseCase: BidNoticeSyncUseCase,
    private val clock: Clock,
) {
    /**
     * 매 5분 정각마다 입찰공고 데이터를 수집합니다.
     * ShedLock을 통해 다중 인스턴스 환경에서도 한 번만 실행되도록 보장합니다.
     * 데이터 유실 방지를 위해 최근 30분치 데이터를 조회하여 Upsert 합니다.
     */
    @Scheduled(cron = "0 */5 * * * *")
    @SchedulerLock(
        name = "syncBidNoticesLock",
        lockAtLeastFor = "4m", // 최소 4분 동안은 락 유지 (중복 실행 완벽 차단)
        lockAtMostFor = "14m", // 최대 14분 후에는 자동 락 해제 (서버가 뻗어서 락을 못 풀었을 때 대비)
    )
    fun syncBidNotices() {
        AppLog.info(log, "BID_SYNC_SCHEDULER_START", "입찰공고 스케줄러 작동 시작")

        val now = LocalDateTime.now(clock)
        val from = now.minusMinutes(30)

        try {
            bidNoticeSyncUseCase.syncNotices(from, now)
            AppLog.info(log, "BID_SYNC_SCHEDULER_END", "입찰공고 스케줄러 작동 완료")
        } catch (e: Exception) {
            AppLog.error(log, "BID_SYNC_SCHEDULER_ERROR", "입찰공고 스케줄러 작동 중 예외 발생", e)
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(BidNoticeSyncScheduler::class.java)
    }
}

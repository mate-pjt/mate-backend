package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRecoveryUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 영속 접수 대상으로만 복구를 깨운다. 기본 비활성 여부와 bounded 실행은 use case가 소유한다. */
@Component
class NaraRangeRecoveryScheduler(
    private val recovery: NaraRangeRecoveryUseCase,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 동시 scheduler tick을 조정하며 외부 호출 성공을 원천 수집 완료로 보고하지 않는다. */
    @Scheduled(fixedDelayString = "\${mate.nara.range-collection.recovery-fixed-delay:15s}")
    @SchedulerLock(name = "naraRangeCollectionRecovery", lockAtLeastFor = "5s", lockAtMostFor = "5m")
    fun recover() {
        try {
            recovery.recover()
        } catch (exception: RuntimeException) {
            AppLog.error(log, "RANGE_RECOVERY_TICK_ERROR", "범위 수집 복구 후보 조회에 실패했습니다.", exception)
        }
    }
}

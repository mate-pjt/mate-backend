package kr.co.mate.mate_api.adapter.input.scheduler.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.global.config.properties.MatchedBidEmailProperties
import kr.co.mate.mate_api.global.logging.AppLog
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 고정 아침 실행과 최신 회차 복구를 같은 입력 계약으로 연결한다. 잠금은 중복 실행 감소용이며 SMTP 중복 보장은 아니다. */
@Component
@ConditionalOnProperty(prefix = "mate.matched-bid-email", name = ["scheduler-enabled"], havingValue = "true", matchIfMissing = false)
class MatchedBidEmailScheduler(
    private val useCase: ProcessMatchedBidEmailUseCase,
    properties: MatchedBidEmailProperties,
) {
    private val log = LoggerFactory.getLogger(MatchedBidEmailScheduler::class.java)

    // 설정 문자열을 application에 전달하지 않는다. 입력 경계에서 주소·원점을 검증한 실행 요청으로 바꾼다.
    private val command =
        ProcessMatchedBidEmailCommand(properties.limits, MatchedBidEmailOrigin(properties.origin), Email.of(properties.from))

    /** KST 매일08:30 최신 회차를 처리한다. 실패는 안전한 집계 로그로 남기며 과거 메일을 몰아 보내지 않는다. */
    @Scheduled(cron = "0 30 8 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "matchedBidEmailWorkerLock", lockAtLeastFor = "100ms", lockAtMostFor = "5m")
    fun daily() {
        execute()
    }

    /** 직전 복구 종료1분 뒤 최신 회차만 재확인한다. 이미 접수가 불명확한 메일을 다시 보내는 복구는 아니다. */
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    @SchedulerLock(name = "matchedBidEmailWorkerLock", lockAtLeastFor = "100ms", lockAtMostFor = "5m")
    fun recover() {
        execute()
    }

    /** 안전한 수치만 기록한다. 기록 건수는 거절·UNKNOWN 결과도 포함하므로 접수 성공 건수로 표현하지 않는다. */
    private fun execute() {
        try {
            val result = useCase.process(command)
            val summary =
                "prepared=${result.prepared} preparationFailed=${result.preparationFailed} " +
                    "failureRecordingFailed=${result.failureRecordingFailed} " +
                    "started=${result.started} recorded=${result.recorded} " +
                    "deliveryFailed=${result.deliveryFailed} cleaned=${result.cleaned} " +
                    "stageFailed=${result.stageFailed} budgetExhausted=${result.budgetExhausted}"
            if (result.stageFailed > 0 || result.preparationFailed > 0 || result.failureRecordingFailed > 0 || result.deliveryFailed > 0) {
                AppLog.warn(log, "MATCHED_BID_EMAIL_BATCH_RESULT", summary)
            } else {
                AppLog.info(log, "MATCHED_BID_EMAIL_BATCH_RESULT", summary)
            }
        } catch (_: Exception) {
            AppLog.error(log, "MATCHED_BID_EMAIL_BATCH_FAILED", "맞춤 공고 이메일 실행이 실패했습니다.")
        }
    }
}

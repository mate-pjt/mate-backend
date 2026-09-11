package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRunResult
import kr.co.mate.mate_api.application.port.input.adminnotification.ProcessAdminNotificationsUseCase
import kr.co.mate.mate_api.global.config.properties.AdminNotificationProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 전체 실행에는 거래가 없다. 각 후보의 첫 묶음을 우선 처리하고 남은 후보를 순환한다. */
@Service
class ProcessAdminNotificationsService(
    private val claims: AdminNotificationClaimService,
    private val delivery: AdminNotificationDeliveryService,
    private val properties: AdminNotificationProperties,
) : ProcessAdminNotificationsUseCase {
    private val log = LoggerFactory.getLogger(ProcessAdminNotificationsService::class.java)

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    override fun processDue(): AdminNotificationRunResult {
        val started = System.nanoTime()
        val seen = mutableSetOf<Long>()
        var delivered = 0L
        var recovered = 0L
        var failures = 0
        val candidates =
            try {
                claims.candidates(remaining(started))
            } catch (exception: RuntimeException) {
                report(exception)
                return AdminNotificationRunResult(0, 0, 0, 1)
            }
        val queue = ArrayDeque(candidates)
        while (queue.isNotEmpty() && remaining(started) > 0) {
            val id = queue.removeFirst()
            seen.add(id)
            try {
                // 만료 회수를 먼저 마친다. 이 거래 중 전체 예산이 끝났으면 새 처리권은 만들지 않는다.
                recovered += claims.expire(id, remaining(started))
                if (remaining(started) <= 0) break
                val claim = claims.claim(id, remaining(started))
                if (claim.accountIds.isEmpty()) continue
                try {
                    // 이미 확보한 묶음은 예산이 끝났어도 전달을 한 번 마무리한다. 새 후보/claim과 구분한다.
                    val count = delivery.deliver(claim)
                    delivered += count
                    if (count > 0) queue.addLast(id)
                } catch (exception: RuntimeException) {
                    failures++
                    report(exception)
                    // commit 응답 유실도 현재 token/상태를 확인한다. C도 실패하면 영구 claim 대신 lease가 남는다.
                    try {
                        recovered += delivery.fail(claim)
                    } catch (failure: RuntimeException) {
                        failures++
                        report(failure)
                    }
                }
            } catch (exception: RuntimeException) {
                // claim의 commit 결과가 불명확해도 같은 실행에서 새 claim을 반복하지 않는다.
                failures++
                report(exception)
            }
        }
        return AdminNotificationRunResult(seen.size, delivered, recovered, failures)
    }

    /**
     * 실행 시작 이후 경과 시간을 빼서 남은 실행 예산을 계산한다.
     *
     * @param started 실행 시작 때 System.nanoTime()으로 얻은 단조 시계 값이며 단위는 나노초다.
     * @return 남은 밀리초. 0 이하면 다음 후보 처리나 새 처리권 확보를 시작하지 않는다.
     */
    private fun remaining(started: Long): Long = properties.runBudgetMillis - (System.nanoTime() - started) / 1_000_000

    /** 오류 메시지/cause/계정 명단은 SQL이나 문구를 포함할 수 있어 종류만 기록한다. */
    private fun report(exception: RuntimeException) {
        AppLog.warn(log, "admin_notification_worker_failed", "exceptionType=${exception.javaClass.simpleName}")
    }
}

package kr.co.mate.mate_api.application.service.account

import jakarta.annotation.PreDestroy
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanupPort
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoStoragePort
import kr.co.mate.mate_api.domain.account.AccountProfilePhotoPolicy
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.time.OffsetDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** 이벤트는 작업자를 깨우기만 한다. 삭제할 계정은 커밋된 DB 예약에서만 읽는다. */
class WithdrawnPhotoCleanupRequested

@Service
class WithdrawnPhotoCleanupService(
    private val requests: WithdrawnPhotoCleanupPort,
    private val photos: WithdrawnPhotoStoragePort,
    private val clock: Clock,
) {
    /**
     * 탈퇴 직후 한 번 지우고 기존 업로드 주소의 유효 기간과 전송 여유 시간이 지난 뒤 다시 검사한다.
     * @return 다음 조회까지의 초. 대기 중인 예약이 없으면 null
     */
    fun processNext(): Long? {
        val task = requests.firstPending() ?: return null
        val started = OffsetDateTime.now(clock)
        if (task.scheduledAt > started) return RETRY_SECONDS
        val deleted =
            try {
                photos.purge(task.accountId)
            } catch (_: RuntimeException) {
                false
            }
        val recheck = task.withdrawnAt.plus(AccountProfilePhotoPolicy.urlDuration.multipliedBy(2))
        val next =
            when {
                !deleted -> {
                    AppLog.warn(log, "WITHDRAWN_PHOTO_DELETE_FAILED", "탈퇴 회원 사진을 다시 삭제합니다.")
                    OffsetDateTime.now(clock).plusSeconds(RETRY_SECONDS)
                }
                started < recheck -> recheck
                else -> null
            }
        requests.reschedule(task, next)
        return 0
    }

    private companion object {
        val log = LoggerFactory.getLogger(WithdrawnPhotoCleanupService::class.java)
    }
}

/** 탈퇴 처리는 저장소 응답을 기다리지 않는다. 한 번에 한 작업만 실행하고 예약이 없으면 멈춘다. */
@Component
@ConditionalOnProperty(prefix = "mate.withdrawn-photo", name = ["worker-enabled"], matchIfMissing = true)
class WithdrawnPhotoCleanupWorker(
    private val service: WithdrawnPhotoCleanupService,
) {
    private val executor =
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "withdrawn-photo").apply { isDaemon = true }
        }

    // 재검사 대기 중에도 새 탈퇴는 바로 처리한다. 즉시 실행과 지연 실행을 각각 하나만 대기시킨다.
    private val immediate = AtomicBoolean()
    private val delayed = AtomicBoolean()
    private val log = LoggerFactory.getLogger(javaClass)

    /** DB 예약을 먼저 확정하므로 종료 중 유실된 신호와 실패한 작업을 재시작 후에도 복구한다. */
    @EventListener(ApplicationReadyEvent::class)
    fun resume() = schedule(0)

    /** 롤백된 탈퇴는 작업자를 깨우지 않는다. */
    @TransactionalEventListener(WithdrawnPhotoCleanupRequested::class)
    fun afterWithdrawal() = schedule(0)

    private fun schedule(seconds: Long) {
        val queued = if (seconds == 0L) immediate else delayed
        if (queued.compareAndSet(false, true)) {
            executor.schedule({
                queued.set(false)
                runNext()
            }, seconds, TimeUnit.SECONDS)
        }
    }

    private fun runNext() {
        val delay =
            try {
                service.processNext()
            } catch (_: RuntimeException) {
                AppLog.warn(log, "WITHDRAWN_PHOTO_RETRY", "탈퇴 회원 사진 삭제 예약을 다시 조회합니다.")
                RETRY_SECONDS
            }
        if (delay != null) schedule(delay)
    }

    /** 실행하지 못한 예약은 DB에 남아 있다. */
    @PreDestroy
    fun stop() {
        executor.shutdownNow()
    }
}

private const val RETRY_SECONDS = 60L

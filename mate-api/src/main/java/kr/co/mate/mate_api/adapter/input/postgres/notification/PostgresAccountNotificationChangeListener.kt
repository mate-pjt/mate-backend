package kr.co.mate.mate_api.adapter.input.postgres.notification

import kr.co.mate.mate_api.application.port.input.notificationrealtime.AccountNotificationRealtimeSignalUseCase
import kr.co.mate.mate_api.global.logging.AppLog
import org.postgresql.PGConnection
import org.slf4j.LoggerFactory
import org.springframework.context.SmartLifecycle
import org.springframework.stereotype.Component
import java.sql.Connection
import java.sql.SQLException
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 한 application 인스턴스에서 전용 JDBC connection과 단일 background thread로 계정 알림 channel을 수신한다.
 *
 * 재연결도 같은 thread에서 직렬 수행해 listener session이 겹치지 않으며, DB 신호는 저장 원본이 아니라 REST 재조회 힌트로만 전달한다.
 *
 * @param connectionFactory 공유 pool과 분리된 bounded JDBC connection 공급자
 * @param signalUseCase 양수 계정 식별자를 전송 기술과 무관한 application 신호로 넘기는 입력 경계
 * @param metrics 계정 식별자 없이 연결·처리 결과를 기록하는 계측기
 * @param healthIndicator readiness와 분리해 listener 상태만 제공하는 health contributor
 */
@Component
class PostgresAccountNotificationChangeListener(
    private val connectionFactory: AccountNotificationPostgresConnectionFactory,
    private val signalUseCase: AccountNotificationRealtimeSignalUseCase,
    private val metrics: AccountNotificationRealtimeMetrics,
    private val healthIndicator: AccountNotificationRealtimeHealthIndicator,
) : SmartLifecycle {
    private val log = LoggerFactory.getLogger(PostgresAccountNotificationChangeListener::class.java)
    private val running = AtomicBoolean(false)
    private val activeConnection = AtomicReference<Connection?>()
    private val lifecycleMonitor = Any()

    @Volatile
    private var workerThread: Thread? = null

    /** application 시작 시 listener 전용 daemon thread를 정확히 하나 시작한다. */
    override fun start() {
        synchronized(lifecycleMonitor) {
            if (running.get() || workerThread?.isAlive == true) return
            running.set(true)
            healthIndicator.connecting()
            workerThread =
                Thread(::runListener, THREAD_NAME).apply {
                    isDaemon = true
                    start()
                }
        }
    }

    /** active connection을 닫고 연결 시도 상한까지 기다려 acquisition 중인 worker도 남기지 않고 종료한다. */
    override fun stop() {
        val thread =
            synchronized(lifecycleMonitor) {
                running.set(false)
                if (workerThread?.isAlive != true) {
                    healthIndicator.stopped()
                    metrics.setListening(false)
                    return
                }
                workerThread
            }
        closeActiveConnection()
        thread?.interrupt()
        try {
            thread?.join(connectionFactory.acquisitionTimeout.toMillis() + STOP_JOIN_GRACE_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (thread?.isAlive == true) {
            AppLog.warn(log, "ACCOUNT_NOTIFICATION_LISTENER_STOP_TIMEOUT", "listener thread가 종료 제한시간을 초과했습니다.")
        }
        synchronized(lifecycleMonitor) {
            if (workerThread === thread && thread?.isAlive != true) workerThread = null
        }
        healthIndicator.stopped()
        metrics.setListening(false)
    }

    /**
     * Spring lifecycle이 listener 시작 여부를 확인한다.
     *
     * @return listener가 시작되어 종료 요청을 받지 않았으면 true
     */
    override fun isRunning(): Boolean = running.get()

    internal fun hasLiveWorker(): Boolean = workerThread?.isAlive == true

    /** 같은 worker에서 연결 수립, notification polling과 실패 뒤 대기를 반복해 listener session을 하나로 유지한다. */
    private fun runListener() {
        val backoff = AccountNotificationListenerBackoff()
        try {
            while (running.get()) {
                try {
                    // 연결이 유지되는 동안 같은 thread가 모든 신호를 순서대로 application 경계에 전달한다.
                    listenUntilFailure(backoff)
                } catch (exception: Exception) {
                    if (!running.get()) break
                    // 연결·LISTEN·polling 실패만 재연결 대상으로 삼고 같은 worker에서 bounded backoff를 기다린다.
                    val delay = backoff.nextDelay()
                    metrics.recordReconnect()
                    healthIndicator.retrying()
                    AppLog.warn(
                        log,
                        "ACCOUNT_NOTIFICATION_LISTENER_RECONNECTING",
                        "failureType=${exception.javaClass.simpleName}, sqlState=${exception.sqlStateOrNone()}, " +
                            "retryDelaySeconds=${delay.seconds}",
                    )
                    waitBeforeRetry(delay)
                }
            }
        } finally {
            running.set(false)
            closeActiveConnection()
            metrics.setListening(false)
            healthIndicator.stopped()
            synchronized(lifecycleMonitor) {
                if (workerThread === Thread.currentThread()) workerThread = null
            }
        }
    }

    /** bounded 전용 connection에서 LISTEN을 확정하고, 종료 중 늦게 열린 connection은 등록 전에 바로 닫는다. */
    private fun listenUntilFailure(backoff: AccountNotificationListenerBackoff) {
        val connection = connectionFactory.open()
        if (!running.get()) {
            closeConnection(connection)
            return
        }
        if (!activeConnection.compareAndSet(null, connection)) {
            closeConnection(connection)
            error("A PostgreSQL listener connection is already active")
        }
        try {
            connection.autoCommit = true
            connection.createStatement().use { statement ->
                statement.execute("SET application_name = '$APPLICATION_NAME'")
                statement.execute("LISTEN $CHANNEL")
            }
            val postgres = connection.unwrap(PGConnection::class.java)
            backoff.reset()
            metrics.setListening(true)
            healthIndicator.listening()
            AppLog.info(log, "ACCOUNT_NOTIFICATION_LISTENER_CONNECTED", "PostgreSQL notification channel 수신을 시작했습니다.")

            while (running.get()) {
                postgres.getNotifications(POLL_TIMEOUT_MILLIS).orEmpty().forEach { notification ->
                    handlePayload(notification.parameter)
                }
            }
        } finally {
            metrics.setListening(false)
            if (activeConnection.compareAndSet(connection, null)) closeConnection(connection)
        }
    }

    /** canonical 양수 Long 문자열만 application 경계로 넘기고 원문 payload는 로그나 metric tag에 남기지 않는다. */
    private fun handlePayload(payload: String?) {
        val accountId = payload?.toLongOrNull()?.takeIf { it > 0L && it.toString() == payload }
        if (accountId == null) {
            metrics.recordMalformed()
            return
        }
        metrics.recordReceived()
        try {
            signalUseCase.signalChanged(accountId)
        } catch (exception: RuntimeException) {
            metrics.recordDeliveryFailure()
            AppLog.warn(
                log,
                "ACCOUNT_NOTIFICATION_SIGNAL_DELIVERY_FAILED",
                "failureType=${exception.javaClass.simpleName}",
            )
        }
    }

    /** 재연결 대기는 listener thread 자체에서 수행해 별도 worker나 중복 session을 만들지 않는다. */
    private fun waitBeforeRetry(delay: Duration) {
        try {
            Thread.sleep(delay.toMillis())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun closeActiveConnection() {
        activeConnection.getAndSet(null)?.let(::closeConnection)
    }

    /** 전용 physical connection을 직접 닫아 polling을 깨우며 종료 경로에서 추가 SQL이나 상태 검사를 수행하지 않는다. */
    private fun closeConnection(connection: Connection) {
        try {
            connection.close()
        } catch (_: SQLException) {
            // 이미 끊긴 전용 connection의 close 실패는 재시도할 수 없으며 식별 정보 없이 종료 상태만 확정한다.
        }
    }

    private fun Exception.sqlStateOrNone(): String = (this as? SQLException)?.sqlState ?: NO_SQL_STATE

    private companion object {
        const val CHANNEL = "mate_account_notification_changed"
        const val APPLICATION_NAME = "mate-notification-realtime-listener"
        const val THREAD_NAME = "account-notification-postgres-listener"
        const val POLL_TIMEOUT_MILLIS = 500
        const val STOP_JOIN_GRACE_MILLIS = 1_000L
        const val NO_SQL_STATE = "NONE"
    }
}

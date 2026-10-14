package kr.co.mate.mate_api.adapter.out.airflow

import jakarta.annotation.PreDestroy
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** 한 JVM의 Airflow 발급을 공유하고 늦은 401이 새 토큰을 지우지 못하게 발급 세대를 관리한다. */
@Component
class AirflowAccessTokenProvider internal constructor(
    private val issue: () -> CompletableFuture<AirflowIssuedToken>,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : AutoCloseable {
    /** 세 Airflow 클라이언트가 같은 빈의 발급과 실패 억제 상태를 공유한다. */
    @Autowired
    constructor(tokenClient: AirflowTokenClient, clock: Clock) : this(tokenClient::issue, clock)

    private val monitor = Any()
    private var generation = 0L
    private var cached: AirflowAccessToken? = null
    private var pending: Pending? = null
    private var blocked: Blocked? = null
    private var closed = false

    /** 마감이 없는 수동 caller는 HTTP 완료까지, range caller는 자기 마감까지만 기다린다. 대기 중단은 공유 발급을 취소하지 않는다. */
    internal fun get(deadline: AirflowRequestDeadline? = null): AirflowAccessToken {
        deadline?.remainingDuration()
        var owner = false
        val flight =
            synchronized(monitor) {
                // monitor를 기다리는 사이 마감이 지나면 캐시 반환과 새 발급도 시작하지 않는다.
                deadline?.remainingDuration()
                if (closed) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
                cached?.takeIf { clock.instant().isBefore(it.token.cacheUntil) }?.let { return it }
                cached = null
                blocked?.takeIf { it.deadline.remainingNanos() > 0 }?.let { throw AirflowAuthException(it.failure) }
                pending ?: Pending(++generation).also {
                    pending = it
                    owner = true
                }
            }
        // 발급 I/O는 lock 밖에서 시작하므로 짧은 마감의 다른 대기자도 제때 빠져나갈 수 있다.
        if (owner) start(flight)
        return try {
            val token =
                if (deadline == null) {
                    flight.result.get()
                } else {
                    flight.result.get(deadline.remainingDuration().toNanos(), TimeUnit.NANOSECONDS)
                }
            deadline?.remainingDuration()
            if (!clock.instant().isBefore(token.token.cacheUntil)) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
            token
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
        } catch (exception: Exception) {
            val safe = if (exception is ExecutionException) exception.cause else exception
            throw AirflowAuthException((safe as? AirflowAuthException)?.failure ?: AirflowAuthFailure.TRANSIENT)
        }
    }

    /** 사용한 세대만 무효화한다. 두 번째 401이면 그 세대의 재발급도 5초 억제하며 새 세대는 보호한다. */
    internal fun reject(
        token: AirflowAccessToken,
        terminal: Boolean = false,
    ) {
        synchronized(monitor) {
            if (token.generation != generation) return
            if (cached?.generation == token.generation) cached = null
            if (terminal) blocked = Blocked(AirflowAuthFailure.REJECTED, AirflowRequestDeadline.after(Duration.ofSeconds(5), nanoTime))
        }
    }

    /** 먼저 등록한 발급만 시작하며 종료와 경쟁하면 새 I/O를 취소한다. */
    private fun start(flight: Pending) {
        if (synchronized(monitor) { closed || pending !== flight }) return
        val issued =
            try {
                issue()
            } catch (_: Exception) {
                CompletableFuture.failedFuture(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
            }
        flight.issuance = issued
        if (synchronized(monitor) { closed || pending !== flight }) issued.cancel(true)
        issued.whenComplete { token, error -> finish(flight, token, error) }
    }

    /**
     * 현재 발급의 유효한 결과만 저장한다. 장애 중 로그인 폭주를 막으려고 실패를 원문 없이 5초 공유한다.
     * 이미 거절되거나 만료된 토큰으로 되돌아가지 않으므로 실패를 성공처럼 숨기지 않는다.
     */
    private fun finish(
        flight: Pending,
        token: AirflowIssuedToken?,
        error: Throwable?,
    ) {
        synchronized(monitor) {
            if (closed || pending !== flight) return
            pending = null
            if (error == null && token != null && clock.instant().isBefore(token.cacheUntil)) {
                val access = AirflowAccessToken(flight.generation, token)
                cached = access
                blocked = null
                flight.result.complete(access)
            } else {
                val failure = (error as? AirflowAuthException)?.failure ?: AirflowAuthFailure.TRANSIENT
                blocked = Blocked(failure, AirflowRequestDeadline.after(Duration.ofSeconds(5), nanoTime))
                flight.result.completeExceptionally(AirflowAuthException(failure))
            }
        }
    }

    /** 종료 뒤 캐시를 반환하지 않으며 공유 발급과 그 대기자들을 원문 없는 실패로 해제한다. */
    @PreDestroy
    override fun close() {
        val flight =
            synchronized(monitor) {
                closed = true
                cached = null
                pending.also { pending = null }
            }
        flight?.result?.completeExceptionally(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
        flight?.issuance?.cancel(true)
    }

    /** 아직 완료하지 않은 공유 발급이다. caller의 대기 마감과 독립된 수명을 가지며 I/O는 monitor 밖에서 연결한다. */
    private class Pending(
        val generation: Long,
    ) {
        val result = CompletableFuture<AirflowAccessToken>()

        @Volatile var issuance: CompletableFuture<AirflowIssuedToken>? = null
    }

    /** 실패 이유와 단조 증가 시간 기준 재발급 억제 구간이다. */
    private class Blocked(
        val failure: AirflowAuthFailure,
        val deadline: AirflowRequestDeadline,
    )
}

/** API 호출이 사용한 JWT와 발급 세대다. 토큰 값은 문자열 진단에 포함하지 않는다. */
internal class AirflowAccessToken(
    val generation: Long,
    internal val token: AirflowIssuedToken,
) {
    val value: String get() = token.value

    /** @return 발급 세대만 포함한 안전한 진단 문자열이다. */
    override fun toString(): String = "AirflowAccessToken(generation=$generation, value=[REDACTED])"
}

package kr.co.mate.mate_api.adapter.out.airflow

import jakarta.annotation.PreDestroy
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Airflow 서비스 계정으로 짧은 JWT를 발급받는다. 원문과 자격증명은 이 HTTP 경계를 벗어나지 않는다. */
@Component
class AirflowTokenClient internal constructor(
    private val origin: URI,
    private val username: String,
    private val password: String,
    private val clock: Clock,
    private val enabled: Boolean = true,
) : AutoCloseable {
    /** 비활성 설정도 빈을 만들 수 있지만 첫 호출 전까지 인증 I/O를 하지 않는다. */
    @Autowired
    constructor(properties: AirflowProperties, clock: Clock) : this(
        if (properties.enabled) URI(properties.baseUrl) else URI("http://localhost"),
        properties.username,
        properties.password,
        clock,
        properties.enabled,
    )

    private val mapper = JsonMapper.builder().build()
    private val http =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
    private val timer =
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "airflow-token-timeout").apply { isDaemon = true }
        }
    private val closed = AtomicBoolean()
    private val requests = ConcurrentHashMap.newKeySet<CompletableFuture<AirflowIssuedToken>>()

    /**
     * 남은 요청 시간과 3초 중 짧은 제한 안에서 한 번만 발급한다. 전체 body는 16KiB 이하다.
     * 반환 future의 취소·실패·완료 때 실제 HTTP future와 body 구독도 함께 정리한다.
     */
    internal fun issue(callerDeadline: AirflowRequestDeadline): CompletableFuture<AirflowIssuedToken> {
        val deadline = callerDeadline.limitedTo(Duration.ofSeconds(3))
        val result = CompletableFuture<AirflowIssuedToken>()
        val response = AtomicReference<CompletableFuture<HttpResponse<ByteArray>>?>()
        val body = AtomicReference<TokenBody?>()
        requests.add(result)
        result.whenComplete { _, _ ->
            body.get()?.cancel()
            response.get()?.cancel(true)
            requests.remove(result)
        }
        try {
            if (!enabled) throw AirflowAuthException(AirflowAuthFailure.REJECTED)
            if (closed.get()) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
            // 헤더만 받은 뒤 끝나지 않도록 발급 전체의 경과 시간에 취소를 건다.
            val timeout =
                timer.schedule(
                    { result.completeExceptionally(AirflowAuthException(AirflowAuthFailure.TRANSIENT)) },
                    deadline.remainingDuration().toNanos(),
                    TimeUnit.NANOSECONDS,
                )
            result.whenComplete { _, _ -> timeout.cancel(false) }
            val request =
                HttpRequest
                    .newBuilder(origin.resolve("/auth/token"))
                    .timeout(deadline.remainingDuration())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(
                        HttpRequest.BodyPublishers.ofByteArray(
                            mapper.writeValueAsBytes(mapOf("username" to username, "password" to password)),
                        ),
                    ).build()
            deadline.remainingDuration()
            if (result.isDone) return result
            val received =
                http.sendAsync(
                    request,
                    HttpResponse.BodyHandler { info ->
                        TokenBody(discard = info.statusCode() != 201).also {
                            body.set(it)
                            if (result.isDone) it.cancel()
                        }
                    },
                )
            response.set(received)
            if (result.isDone) received.cancel(true)
            received.whenComplete { value, failure ->
                try {
                    if (failure != null) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
                    deadline.remainingDuration()
                    // 실패 응답은 body를 해석하거나 보관하지 않고 상태 코드만 분류한다.
                    if (value.statusCode() != 201) throw AirflowAuthException(classify(value.statusCode()))
                    result.complete(parse(value.body()))
                } catch (exception: Exception) {
                    result.completeExceptionally(
                        AirflowAuthException(
                            (exception as? AirflowAuthException)?.failure ?: AirflowAuthFailure.TRANSIENT,
                        ),
                    )
                }
            }
        } catch (exception: Exception) {
            result.completeExceptionally(
                AirflowAuthException((exception as? AirflowAuthException)?.failure ?: AirflowAuthFailure.TRANSIENT),
            )
        }
        return result
    }

    /** 잘못된 성공 응답은 일시 실패, redirect와 일반 4xx는 재시도로 고칠 수 없는 인증 거절이다. */
    private fun classify(status: Int): AirflowAuthFailure =
        if (status in 200..299 || status in setOf(408, 429) || status >= 500) AirflowAuthFailure.TRANSIENT else AirflowAuthFailure.REJECTED

    /**
     * JWT exp는 인증 검증이 아니라 캐시 수명 계산에만 쓴다. 과도하게 긴 exp도 수신부터 1시간까지만 인정한다.
     * API 전송 중 만료되지 않도록 60초 먼저 갱신하며, 그 여유조차 없는 토큰은 사용하지 않는다.
     */
    private fun parse(bytes: ByteArray): AirflowIssuedToken {
        val token = mapper.readTree(bytes).path("access_token")
        require(token.isString)
        val value = token.asText()
        val parts = value.split('.')
        require(
            parts.size == 3 &&
                parts.all { it.isNotEmpty() && it.all { char -> char.isLetterOrDigit() && char.code < 128 || char == '-' || char == '_' } },
        )
        require(mapper.readTree(Base64.getUrlDecoder().decode(parts[0])).isObject)
        val exp = mapper.readTree(Base64.getUrlDecoder().decode(parts[1])).path("exp")
        require(exp.isIntegralNumber && exp.canConvertToLong())
        val now = clock.instant()
        val cacheUntil = minOf(Instant.ofEpochSecond(exp.asLong()), now.plusSeconds(3600)).minusSeconds(60)
        require(cacheUntil.isAfter(now))
        return AirflowIssuedToken(value, cacheUntil)
    }

    /** 애플리케이션 종료 시 진행 중인 발급과 이 클라이언트가 소유한 연결·타이머를 해제한다. */
    @PreDestroy
    override fun close() {
        closed.set(true)
        // 완료 콜백이 요청을 동시에 제거할 수 있으므로 동시성 안전 집합을 직접 순회한다.
        requests.forEach { it.cancel(true) }
        http.shutdownNow()
        timer.shutdownNow()
    }

    /** 성공 body만 최대 16KiB까지 보관하며 실패 body는 수신 즉시 버린다. */
    private class TokenBody(
        private val discard: Boolean,
    ) : HttpResponse.BodySubscriber<ByteArray> {
        private val result = CompletableFuture<ByteArray>()
        private val output = ByteArrayOutputStream()
        private var subscription: Flow.Subscription? = null

        /** @return 전체 bounded body가 끝나야 완료되는 발급 응답이다. */
        override fun getBody(): CompletionStage<ByteArray> = result

        /**
         * 실패 body는 보관하지 않고 취소하며 성공 응답만 한 조각씩 요청한다.
         * @param value 실제 HTTP 수신의 소유 구독이다.
         */
        @Synchronized
        override fun onSubscribe(value: Flow.Subscription) {
            if (result.isDone || discard) {
                value.cancel()
                if (discard) result.complete(byteArrayOf())
                return
            }
            subscription = value
            value.request(1)
        }

        /**
         * 한도를 넘는 조각은 복사하기 전에 수신을 끊는다.
         * @param items 다음 응답 조각들로, 합계 16KiB까지만 보관한다.
         */
        @Synchronized
        override fun onNext(items: List<ByteBuffer>) {
            if (result.isDone) return
            if (items.sumOf { it.remaining().toLong() } > 16384L - output.size()) {
                cancel()
                return
            }
            items.forEach { buffer ->
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                output.write(bytes)
            }
            subscription?.request(1)
        }

        /**
         * 네트워크 원문 오류는 저장하지 않는다.
         * @param error 버릴 원본 I/O 오류다.
         */
        override fun onError(error: Throwable) {
            cancel()
        }

        /** 크기 제한 안에서 완료한 경우에만 응답 bytes를 내준다. */
        @Synchronized
        override fun onComplete() {
            result.complete(output.toByteArray())
        }

        /** 실제 구독을 종료하고 원문 없는 실패로 닫는다. */
        @Synchronized
        fun cancel() {
            subscription?.cancel()
            result.completeExceptionally(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
        }
    }
}

/** 원문 body·주소·계정 없이 공유할 수 있는 인증 실패 분류다. */
internal enum class AirflowAuthFailure { TRANSIENT, REJECTED }

/** 원본 cause/suppressed를 보관하지 않아 상위 로깅 경계에서도 비밀값을 노출하지 않는다. */
internal class AirflowAuthException(
    val failure: AirflowAuthFailure,
) : RuntimeException("Airflow authentication ${failure.name}", null, false, false)

/** 발급된 비밀 토큰과 캐시에 허용된 마지막 시각이다. 문자열 표현은 값을 포함하지 않는다. */
internal class AirflowIssuedToken(
    val value: String,
    val cacheUntil: Instant,
) {
    /** @return 비밀값을 제거한 타입 이름이다. */
    override fun toString(): String = "AirflowIssuedToken([REDACTED])"
}

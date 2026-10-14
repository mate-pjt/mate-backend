package kr.co.mate.mate_api.adapter.out.airflow

import jakarta.annotation.PreDestroy
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.apache.hc.client5.http.classic.methods.HttpPost
import org.apache.hc.client5.http.config.ConnectionConfig
import org.apache.hc.client5.http.config.RequestConfig
import org.apache.hc.client5.http.config.TlsConfig
import org.apache.hc.client5.http.impl.classic.HttpClients
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder
import org.apache.hc.core5.http.ClassicHttpResponse
import org.apache.hc.core5.http.ContentType
import org.apache.hc.core5.http.io.SocketConfig
import org.apache.hc.core5.http.io.entity.ByteArrayEntity
import org.apache.hc.core5.io.CloseMode
import org.apache.hc.core5.util.Timeout
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Airflow 서비스 계정으로 JWT를 발급받는다. 원문과 자격증명은 이 HTTP 경계를 벗어나지 않는다.
 * @param properties 검증된 origin·서비스 계정과 유한한 연결·읽기 제한이다.
 * @param clock 수신한 JWT를 캐시에 보관할 수 있는 시각을 계산하는 기준이다.
 */
@Component
class AirflowTokenClient(
    private val properties: AirflowProperties,
    private val clock: Clock,
) : AutoCloseable {
    private val mapper = JsonMapper.builder().build()
    private val connectTimeout = Timeout.ofMilliseconds(properties.connectTimeout.toMillis())
    private val readTimeout = Timeout.ofMilliseconds(properties.readTimeout.toMillis())
    private val http =
        HttpClients
            .custom()
            .setConnectionManager(
                PoolingHttpClientConnectionManagerBuilder
                    .create()
                    .setDefaultConnectionConfig(
                        ConnectionConfig
                            .custom()
                            .setConnectTimeout(connectTimeout)
                            .setSocketTimeout(readTimeout)
                            .build(),
                    ).setDefaultSocketConfig(SocketConfig.custom().setSoTimeout(readTimeout).build())
                    .setDefaultTlsConfig(TlsConfig.custom().setHandshakeTimeout(connectTimeout).build())
                    .build(),
            ).setDefaultRequestConfig(
                RequestConfig
                    .custom()
                    .setConnectionRequestTimeout(connectTimeout)
                    .setResponseTimeout(readTimeout)
                    .setAuthenticationEnabled(false)
                    .setProtocolUpgradeEnabled(false)
                    .build(),
            ).disableRedirectHandling()
            .disableAutomaticRetries()
            .disableCookieManagement()
            .disableContentCompression()
            .build()
    private val workers = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("airflow-token-", 0).factory())
    private val closed = AtomicBoolean()
    private val requests = ConcurrentHashMap.newKeySet<Issuance>()

    /**
     * 전체 경과시간 대신 연결·소켓 읽기의 정체를 제한해 한 번 발급한다. 성공 body는 최대 16KiB다.
     * 반환 future를 취소하면 이 발급의 request/socket과 worker까지 취소하며 다른 발급에는 영향을 주지 않는다.
     */
    internal fun issue(): CompletableFuture<AirflowIssuedToken> {
        if (!properties.enabled) return CompletableFuture.failedFuture(AirflowAuthException(AirflowAuthFailure.REJECTED))
        if (closed.get()) return CompletableFuture.failedFuture(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
        val issuance = Issuance(HttpPost(URI(properties.baseUrl).resolve("/auth/token")))
        requests.add(issuance)
        issuance.result.whenComplete { _, _ ->
            if (issuance.result.isCancelled) issuance.cancel()
            requests.remove(issuance)
        }
        // 작업 handle은 제출 전에 만들어 취소와 worker 시작 순서가 뒤집혀도 같은 자원을 닫는다.
        if (closed.get()) {
            issuance.result.cancel(true)
        } else {
            try {
                workers.execute(issuance.worker)
            } catch (_: Exception) {
                issuance.cancel()
                issuance.result.completeExceptionally(AirflowAuthException(AirflowAuthFailure.TRANSIENT))
            }
        }
        return issuance.result
    }

    /** 발급 하나의 HTTP 수신과 정리를 끝낸 다음에만 안전한 결과를 공유한다. */
    private fun execute(issuance: Issuance) {
        var response: ClassicHttpResponse? = null
        var token: AirflowIssuedToken? = null
        var failure: AirflowAuthFailure? = null
        try {
            if (closed.get() || issuance.result.isDone) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
            val request = issuance.request
            request.setHeader("Accept", "application/json")
            request.entity =
                ByteArrayEntity(
                    mapper.writeValueAsBytes(mapOf("username" to properties.username, "password" to properties.password)),
                    ContentType.APPLICATION_JSON,
                )
            // 자동 response handler의 실패 body drain을 피하고 헤더 상태를 먼저 확정한다.
            response = http.executeOpen(null, request, null)
            if (response.code != 201) throw AirflowAuthException(classify(response.code))
            token = parse(readBody(response.entity.content))
        } catch (exception: Exception) {
            failure = (exception as? AirflowAuthException)?.failure ?: AirflowAuthFailure.TRANSIENT
            // 불완전 body의 close는 나머지를 읽을 수 있어 먼저 연결을 끊는다.
            issuance.request.cancel()
        } finally {
            try {
                response?.close()
            } catch (_: Exception) {
                issuance.request.cancel()
                if (failure == null) failure = AirflowAuthFailure.TRANSIENT
            }
        }
        if (failure != null) {
            issuance.result.completeExceptionally(AirflowAuthException(failure))
        } else {
            issuance.result.complete(token!!)
        }
    }

    /** 수신한 bytes만 세며 한도 다음 1byte는 저장하지 않는다. 종료되지 않는 초과 body도 즉시 거절한다. */
    private fun readBody(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (output.size() < 16384) {
            val count = input.read(buffer, 0, minOf(buffer.size, 16384 - output.size()))
            if (count < 0) return output.toByteArray()
            output.write(buffer, 0, count)
        }
        if (input.read() != -1) throw AirflowAuthException(AirflowAuthFailure.TRANSIENT)
        return output.toByteArray()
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

    /** 진행 발급을 취소하고 이 빈만 소유한 HTTP pool과 virtual worker를 기다림 없이 종료한다. */
    @PreDestroy
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        requests.toList().forEach { it.result.cancel(true) }
        try {
            http.close(CloseMode.IMMEDIATE)
        } catch (_: Exception) {
            // 종료 실패의 원문도 상위 Spring 종료 로그로 넘기지 않는다.
        } finally {
            workers.shutdownNow()
        }
    }

    /** request와 실행 전부터 존재하는 worker handle을 묶어 취소 등록 경쟁을 없앤다. */
    private inner class Issuance(
        val request: HttpPost,
    ) {
        val result = CompletableFuture<AirflowIssuedToken>()
        val worker = FutureTask<Unit> { execute(this) }

        /** 취소는 실제 소켓을 먼저 끊고 대기 중이거나 실행 중인 worker도 중단한다. 정상 완료에는 호출하지 않는다. */
        fun cancel() {
            request.cancel()
            worker.cancel(true)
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

package kr.co.mate.mate_api.adapter.out.airflow

import jakarta.annotation.PreDestroy
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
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
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.Flow
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 결정적 DAG identity만 전송한다. 인증 복구 한 번을 포함해 body 완료까지 단일 15초 제한을 적용한다. */
@Component
class AirflowRangeCollectionClient internal constructor(
    properties: AirflowProperties,
    private val tokens: AirflowAccessTokenProvider,
    private val nanoTime: () -> Long,
) : NaraRangeDispatchPort {
    /** 인증 공유 빈을 주입하며 실제 경과 시간 제한에는 벽시계와 독립적인 시간을 사용한다. */
    @Autowired
    constructor(properties: AirflowProperties, tokens: AirflowAccessTokenProvider) : this(properties, tokens, System::nanoTime)

    private val availability = AirflowAvailabilityAdapter(properties)
    private val baseUrl = properties.baseUrl.trimEnd('/')
    private val mapper = JsonMapper.builder().build()
    private val http =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
    private val timer =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "range-http-timeout").apply {
                isDaemon =
                    true
            }
        }

    override fun execute(work: NaraRangeDispatchWork): NaraRangeDispatchOutcome {
        val deadline = AirflowRequestDeadline.after(Duration.ofSeconds(15), nanoTime)
        // 복구·재확인 경로도 HTTP 요청을 만들기 전에 실행 환경의 외부 호출 제한을 적용한다.
        availability.requireAvailable()
        val expected =
            mapOf(
                "requestId" to work.requestId.toString(),
                "targetId" to work.targetId.toString(),
                "attemptId" to work.attemptId.toString(),
            )
        require(work.requestId > 0 && work.targetId > 0 && work.attemptId > 0 && work.dagRunId == "mate_range_attempt_${work.attemptId}")
        return try {
            // 발급 대기부터 401 복구까지 동일한 마감을 전달하여 HTTP 재전송이 시간을 새로 받지 않게 한다.
            var token = tokens.get(deadline)
            var received = send(work, expected, token, deadline)
            if (received.statusCode() == 401) {
                tokens.reject(token)
                token = tokens.get(deadline)
                received = send(work, expected, token, deadline)
                if (received.statusCode() == 401) tokens.reject(token, terminal = true)
            }
            deadline.remainingDuration()
            when {
                received.statusCode() == 404 -> NaraRangeDispatchOutcome.NOT_FOUND
                received.statusCode() in setOf(401, 403) -> NaraRangeDispatchOutcome.REJECTED
                received.statusCode() in setOf(408, 409, 429) || received.statusCode() >= 500 -> NaraRangeDispatchOutcome.UNKNOWN
                received.statusCode() !in 200..299 -> NaraRangeDispatchOutcome.REJECTED
                else -> matchOutcome(received.body(), work.dagRunId, expected)
            }
        } catch (exception: AirflowAuthException) {
            if (exception.failure == AirflowAuthFailure.REJECTED) NaraRangeDispatchOutcome.REJECTED else NaraRangeDispatchOutcome.UNKNOWN
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            NaraRangeDispatchOutcome.UNKNOWN
        } catch (_: Exception) {
            NaraRangeDispatchOutcome.UNKNOWN
        }
    }

    /** 남은 시간 안에서만 동일 DAG identity를 전송하고, body까지 완료하지 못하면 실제 I/O를 취소한다. */
    private fun send(
        work: NaraRangeDispatchWork,
        expected: Map<String, String>,
        token: AirflowAccessToken,
        deadline: AirflowRequestDeadline,
    ): HttpResponse<ByteArray> {
        val path = "/api/v2/dags/nara_bid_backfill_sync/dagRuns"
        val builder =
            HttpRequest
                .newBuilder(
                    URI.create(
                        baseUrl + path + if (work.action == NaraRangeDispatchAction.GET) "/${work.dagRunId}" else "",
                    ),
                ).timeout(deadline.remainingDuration())
                .header("Accept", "application/json")
        builder.header("Authorization", "Bearer ${token.value}")
        if (work.action == NaraRangeDispatchAction.POST) {
            builder.header("Content-Type", "application/json").POST(
                HttpRequest.BodyPublishers.ofByteArray(
                    mapper.writeValueAsBytes(
                        mapOf("dag_run_id" to work.dagRunId, "logical_date" to null, "conf" to expected),
                    ),
                ),
            )
        } else {
            builder.GET()
        }
        val body = AtomicReference<LimitedBody?>()
        val finished = AtomicBoolean()
        deadline.remainingDuration()
        val response =
            http.sendAsync(
                builder.build(),
                HttpResponse.BodyHandler {
                    LimitedBody().also {
                        body.set(it)
                        if (finished.get()) it.cancel()
                    }
                },
            )
        return try {
            // sendAsync 완료는 이 subscriber가 body 전체를 받았을 때다. 헤더 수신만으로 timeout을 해제하지 않는다.
            response.get(deadline.remainingDuration().toNanos(), TimeUnit.NANOSECONDS)
        } finally {
            // HTTP future와 실제 body subscription을 함께 취소해 느린 서버가 scheduler 밖에서 계속 읽히지 않게 한다.
            finished.set(true)
            body.get()?.cancel()
            response.cancel(true)
        }
    }

    /** 제한 안에서 수신한 DAG ID와 정확히 세 개의 문자열 conf만 대조하며 원문을 오류에 포함하지 않는다. */
    private fun matchOutcome(
        bytes: ByteArray,
        dagRunId: String,
        expected: Map<String, String>,
    ): NaraRangeDispatchOutcome =
        try {
            val root = mapper.readTree(bytes)
            val conf = root.path("conf")
            if (!root.has("dag_id") || !root.has("dag_run_id") || !root.has("conf")) {
                NaraRangeDispatchOutcome.UNKNOWN
            } else if (root.path("dag_id").asText() == "nara_bid_backfill_sync" &&
                root.path("dag_run_id").asText() == dagRunId &&
                conf.isObject &&
                conf.size() == 3 &&
                expected.all { (key, value) -> conf.path(key).isString && conf.path(key).asText() == value }
            ) {
                NaraRangeDispatchOutcome.MATCHED
            } else {
                NaraRangeDispatchOutcome.REJECTED
            }
        } catch (_: Exception) {
            NaraRangeDispatchOutcome.UNKNOWN
        }

    /** application 종료 시 HTTP 연결과 작은 timeout timer를 함께 해제한다. */
    @PreDestroy
    fun close() {
        http.shutdownNow()
        timer.shutdownNow()
    }

    /** chunk를 최대 256KiB까지만 보관하며 10초 동안 다음 body가 없으면 subscription을 취소한다. */
    private inner class LimitedBody : HttpResponse.BodySubscriber<ByteArray> {
        private val result = CompletableFuture<ByteArray>()
        private val output = ByteArrayOutputStream()
        private var subscription: Flow.Subscription? = null
        private var idle: ScheduledFuture<*>? = null

        /**
         * HTTP 완료 future는 전체 제한된 body를 수신한 뒤에만 완료한다.
         * @return 크기/시간 제한을 지킨 응답 bytes이며 중단된 수신은 예외로 완료한다.
         */
        override fun getBody(): CompletionStage<ByteArray> = result

        /**
         * body를 한 chunk씩 요청하여 상한 검사보다 먼저 무제한 materialize하지 않는다.
         * @param value 실제 네트워크 수신을 요청하거나 취소할 구독이다.
         */
        @Synchronized
        override fun onSubscribe(value: Flow.Subscription) {
            if (result.isDone) {
                value.cancel()
                return
            }
            subscription = value
            armTimeout()
            value.request(1)
        }

        /**
         * 수신한 chunk 전체의 크기를 먼저 대조하며 초과 body는 저장하지 않는다.
         * @param items 이번에 도착한 응답 조각이며 남은 보관 용량보다 크면 수신을 취소한다.
         */
        @Synchronized
        override fun onNext(items: List<ByteBuffer>) {
            if (result.isDone) return
            val size = items.sumOf { it.remaining().toLong() }
            if (size > 262144L - output.size()) {
                cancel()
                return
            }
            items.forEach { buffer ->
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                output.write(bytes)
            }
            armTimeout()
            subscription?.request(1)
        }

        /**
         * I/O 실패는 안전한 UNKNOWN 결과로만 변환하도록 future를 실패시킨다.
         * @param error 네트워크 수신 실패이며 원문과 함께 외부에 노출하지 않는다.
         */
        @Synchronized
        override fun onError(error: Throwable) {
            idle?.cancel(false)
            result.completeExceptionally(IllegalStateException("Range HTTP response incomplete"))
        }

        /** 정상 body 완료 때만 bounded bytes를 반환한다. */
        @Synchronized
        override fun onComplete() {
            idle?.cancel(false)
            result.complete(output.toByteArray())
        }

        /** caller의 절대 마감과 읽기 유예 만료가 실제 네트워크 수신을 중단한다. */
        @Synchronized
        fun cancel() {
            idle?.cancel(false)
            subscription?.cancel()
            result.completeExceptionally(IllegalStateException("Range HTTP response incomplete"))
        }

        /** 마지막 body 도착부터 읽기 유예를 다시 세며 caller의 절대 15초 마감은 연장하지 않는다. */
        private fun armTimeout() {
            idle?.cancel(false)
            idle = timer.schedule({ cancel() }, 10, TimeUnit.SECONDS)
        }
    }
}

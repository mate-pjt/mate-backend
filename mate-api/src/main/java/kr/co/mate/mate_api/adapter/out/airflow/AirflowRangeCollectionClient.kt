package kr.co.mate.mate_api.adapter.out.airflow

import jakarta.annotation.PreDestroy
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchWork
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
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
import java.util.concurrent.atomic.AtomicReference

/** 결정적 DAG identity만 전송한다. HTTP body 완료까지 취소 가능한 제한을 두고 내부 재시도는 하지 않는다. */
@Component
class AirflowRangeCollectionClient(
    properties: AirflowProperties,
) : NaraRangeDispatchPort {
    private val availability = AirflowAvailabilityAdapter(properties)
    private val baseUrl = properties.baseUrl.trimEnd('/')
    private val authToken = properties.authToken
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
        // 복구·재확인 경로도 HTTP 요청을 만들기 전에 실행 환경의 외부 호출 제한을 적용한다.
        availability.requireAvailable()
        val expected =
            mapOf(
                "requestId" to work.requestId.toString(),
                "targetId" to work.targetId.toString(),
                "attemptId" to work.attemptId.toString(),
            )
        require(work.requestId > 0 && work.targetId > 0 && work.attemptId > 0 && work.dagRunId == "mate_range_attempt_${work.attemptId}")
        val path = "/api/v2/dags/nara_bid_backfill_sync/dagRuns"
        val builder =
            HttpRequest
                .newBuilder(
                    URI.create(
                        baseUrl + path + if (work.action == NaraRangeDispatchAction.GET) "/${work.dagRunId}" else "",
                    ),
                ).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
        if (authToken.isNotBlank()) builder.header("Authorization", "Bearer $authToken")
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
        val response = http.sendAsync(builder.build(), HttpResponse.BodyHandler { LimitedBody().also(body::set) })
        return try {
            // sendAsync 완료는 이 subscriber가 body 전체를 받았을 때다. 헤더 수신만으로 timeout을 해제하지 않는다.
            val received = response.get(15, TimeUnit.SECONDS)
            when {
                received.statusCode() == 404 -> NaraRangeDispatchOutcome.NOT_FOUND
                received.statusCode() in setOf(401, 403) -> NaraRangeDispatchOutcome.REJECTED
                received.statusCode() in setOf(408, 409, 429) || received.statusCode() >= 500 -> NaraRangeDispatchOutcome.UNKNOWN
                received.statusCode() !in 200..299 -> NaraRangeDispatchOutcome.REJECTED
                else -> matchOutcome(received.body(), work.dagRunId, expected)
            }
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            NaraRangeDispatchOutcome.UNKNOWN
        } catch (_: Exception) {
            NaraRangeDispatchOutcome.UNKNOWN
        } finally {
            // HTTP future와 실제 body subscription을 함께 취소해 느린 서버가 scheduler 밖에서 계속 읽히지 않게 한다.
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
            result.completeExceptionally(error)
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

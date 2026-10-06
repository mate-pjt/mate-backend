package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerPermanentException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerTransientException
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.retry.annotation.Backoff
import org.springframework.retry.annotation.Retryable
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.net.HttpURLConnection
import java.time.Duration

/** Airflow stable REST API로 수동 기초금액 DAG Run을 멱등 제출한다. */
@Component
class AirflowManualCollectionClient(
    properties: AirflowProperties,
    tokens: AirflowAccessTokenProvider,
) : BidNoticeBaseAmountManualCollectionTriggerPort {
    private val availability = AirflowAvailabilityAdapter(properties)
    private val manualDagId = properties.manualDagId
    private val request = AirflowManualRequest(properties, tokens)

    @Retryable(
        retryFor = [AirflowTemporarilyUnavailableException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.airflow.retry-delay:500}"),
    )
    override fun trigger(requestId: Long) {
        // commit 후 이벤트나 복원된 기존 작업도 인증을 시작하기 전에 실행 환경을 확인한다.
        availability.requireAvailable()
        request.submit(
            manualDagId,
            mapOf(
                "dag_run_id" to "mate-base-amount-manual-$requestId",
                "logical_date" to null,
                "conf" to mapOf("manualRequestId" to requestId),
            ),
            setOf(429),
        )
    }
}

/** Airflow stable REST API로 구매품목 수동 DAG Run을 멱등 제출한다. */
@Component
class AirflowPurchaseItemManualCollectionClient(
    properties: AirflowProperties,
    tokens: AirflowAccessTokenProvider,
) : BidNoticePurchaseItemManualCollectionTriggerPort {
    private val availability = AirflowAvailabilityAdapter(properties)
    private val manualDagId = properties.purchaseItemManualDagId
    private val request = AirflowManualRequest(properties, tokens)

    @Retryable(
        retryFor = [AirflowTemporarilyUnavailableException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.airflow.retry-delay:500}"),
    )
    override fun trigger(
        requestId: Long,
        triggerGeneration: Long,
    ) {
        // 복구 경로에도 동일한 외부 호출 경계를 적용한 뒤 고정된 제출 회차를 전송한다.
        availability.requireAvailable()
        request.submit(
            manualDagId,
            mapOf(
                "dag_run_id" to "mate-purchase-item-manual-$requestId-g$triggerGeneration",
                "logical_date" to null,
                "conf" to mapOf("requestId" to requestId, "triggerGeneration" to triggerGeneration),
            ),
            setOf(408, 429),
        )
    }
}

/** 두 수동 DAG의 HTTP 인증과 원문 없는 오류 변환을 공유한다. outer retry는 호출 빈이 소유한다. */
private class AirflowManualRequest(
    properties: AirflowProperties,
    private val tokens: AirflowAccessTokenProvider,
) {
    private val restClient by lazy {
        RestClient
            .builder()
            .baseUrl(properties.baseUrl)
            .requestFactory(
                object : SimpleClientHttpRequestFactory() {
                    /**
                     * 토큰이 붙은 POST를 다른 주소로 전달하지 않도록 redirect를 금지한다.
                     * @param connection 이번 DAG 요청의 연결이다.
                     * @param httpMethod 기존 멱등 요청의 HTTP method다.
                     */
                    override fun prepareConnection(
                        connection: HttpURLConnection,
                        httpMethod: String,
                    ) {
                        super.prepareConnection(connection, httpMethod)
                        connection.instanceFollowRedirects = false
                    }
                }.apply {
                    setConnectTimeout(properties.connectTimeout)
                    setReadTimeout(properties.readTimeout)
                },
            ).build()
    }

    /**
     * 같은 DAG·본문으로 401만 한 번 복구한다. 각 토큰 발급은 3초 이내이며 기존 수동 HTTP timeout은 유지한다.
     * @param dagId 호출 클라이언트가 소유한 고정 DAG 이름이다.
     * @param body 재전송에도 바뀌지 않는 DAG run ID와 conf다.
     * @param transientStatuses 기존 DAG별 재시도 대상인 4xx 상태들이다.
     * @throws AirflowTemporarilyUnavailableException 인증·DAG 호출의 일시 실패다.
     * @throws AirflowTriggerRejectedException 인증 거절이나 재시도 대상이 아닌 DAG 응답이다.
     */
    fun submit(
        dagId: String,
        body: Map<String, Any?>,
        transientStatuses: Set<Int>,
    ) {
        try {
            var token = tokens.get(AirflowRequestDeadline.after(Duration.ofSeconds(3)))
            repeat(2) { attempt ->
                val status =
                    restClient
                        .post()
                        .uri("/api/v2/dags/{dagId}/dagRuns", dagId)
                        .headers { it.setBearerAuth(token.value) }
                        .body(body)
                        .exchange { _, response -> response.statusCode.value() }!!
                // 인증 복구에도 최초 본문과 멱등 식별자를 그대로 쓴다.
                if (status == 401) {
                    tokens.reject(token, terminal = attempt == 1)
                    if (attempt == 1) throw AirflowTriggerRejectedException(401)
                    token = tokens.get(AirflowRequestDeadline.after(Duration.ofSeconds(3)))
                } else {
                    when {
                        status in 200..299 || status == 409 -> return
                        status in transientStatuses || status >= 500 -> throw AirflowTemporarilyUnavailableException()
                        else -> throw AirflowTriggerRejectedException(status)
                    }
                }
            }
        } catch (exception: AirflowAuthException) {
            if (exception.failure == AirflowAuthFailure.REJECTED) throw AirflowTriggerRejectedException(401)
            throw AirflowTemporarilyUnavailableException()
        } catch (exception: AirflowTemporarilyUnavailableException) {
            throw exception
        } catch (exception: AirflowTriggerRejectedException) {
            throw exception
        } catch (_: Exception) {
            // URL, body, 원본 cause와 suppressed는 상위 재시도·로그 경계로 넘기지 않는다.
            throw AirflowTemporarilyUnavailableException()
        }
    }
}

/** 수동 호출 port의 일시 실패 계약에 원문 없는 원인만 전달한다. */
class AirflowTemporarilyUnavailableException :
    ManualCollectionTriggerTransientException(
        "Airflow 수동 수집 요청을 일시적으로 처리할 수 없습니다.",
        AirflowAuthException(AirflowAuthFailure.TRANSIENT),
    )

/** 수동 호출 port의 영구 거절 계약에 안전한 상태 코드만 전달한다. */
class AirflowTriggerRejectedException(
    statusCode: Int,
) : ManualCollectionTriggerPermanentException(
        statusCode,
        "Airflow가 수동 수집 요청을 거부했습니다. status=$statusCode",
        AirflowAuthException(AirflowAuthFailure.REJECTED),
    )

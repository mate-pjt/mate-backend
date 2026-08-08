package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerPermanentException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerTransientException
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.retry.annotation.Backoff
import org.springframework.retry.annotation.Retryable
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient

/** Airflow stable REST API로 수동 기초금액 DAG Run을 멱등 제출한다. */
@Component
class AirflowManualCollectionClient(
    properties: AirflowProperties,
) : BidNoticeBaseAmountManualCollectionTriggerPort {
    private val manualDagId = properties.manualDagId
    private val authToken = properties.authToken
    private val restClient =
        RestClient
            .builder()
            .baseUrl(properties.baseUrl)
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(properties.connectTimeout)
                    setReadTimeout(properties.readTimeout)
                },
            ).build()

    @Retryable(
        retryFor = [AirflowTemporarilyUnavailableException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.airflow.retry-delay:500}"),
    )
    override fun trigger(requestId: Long) {
        try {
            restClient
                .post()
                .uri("/api/v2/dags/{dagId}/dagRuns", manualDagId)
                .headers { headers ->
                    if (authToken.isNotBlank()) headers.set(HttpHeaders.AUTHORIZATION, "Bearer $authToken")
                }.body(
                    mapOf<String, Any?>(
                        "dag_run_id" to "mate-base-amount-manual-$requestId",
                        "logical_date" to null,
                        "conf" to mapOf("manualRequestId" to requestId),
                    ),
                ).retrieve()
                .toBodilessEntity()
        } catch (exception: HttpClientErrorException) {
            if (exception.statusCode == HttpStatus.CONFLICT) return
            if (exception.statusCode.value() == 429) {
                throw AirflowTemporarilyUnavailableException("Airflow가 수동 수집 요청을 제한했습니다.", exception)
            }
            throw AirflowTriggerRejectedException(
                exception.statusCode.value(),
                "Airflow가 수동 수집 DAG 요청을 거부했습니다. status=${exception.statusCode.value()}",
                exception,
            )
        } catch (exception: HttpServerErrorException) {
            throw AirflowTemporarilyUnavailableException(
                "Airflow가 수동 수집 DAG 요청을 처리하지 못했습니다. status=${exception.statusCode.value()}",
                exception,
            )
        } catch (exception: ResourceAccessException) {
            throw AirflowTemporarilyUnavailableException("Airflow 수동 수집 DAG 요청에 연결할 수 없습니다.", exception)
        }
    }
}

/** Airflow stable REST API로 구매품목 수동 DAG Run을 멱등 제출한다. */
@Component
class AirflowPurchaseItemManualCollectionClient(
    properties: AirflowProperties,
) : BidNoticePurchaseItemManualCollectionTriggerPort {
    private val manualDagId = properties.purchaseItemManualDagId
    private val authToken = properties.authToken
    private val restClient =
        RestClient
            .builder()
            .baseUrl(properties.baseUrl)
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(properties.connectTimeout)
                    setReadTimeout(properties.readTimeout)
                },
            ).build()

    @Retryable(
        retryFor = [AirflowTemporarilyUnavailableException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.airflow.retry-delay:500}"),
    )
    override fun trigger(
        requestId: Long,
        triggerGeneration: Long,
    ) {
        try {
            restClient
                .post()
                .uri("/api/v2/dags/{dagId}/dagRuns", manualDagId)
                .headers { headers ->
                    if (authToken.isNotBlank()) headers.set(HttpHeaders.AUTHORIZATION, "Bearer $authToken")
                }.body(
                    mapOf<String, Any?>(
                        "dag_run_id" to "mate-purchase-item-manual-$requestId-g$triggerGeneration",
                        "logical_date" to null,
                        "conf" to mapOf("requestId" to requestId, "triggerGeneration" to triggerGeneration),
                    ),
                ).retrieve()
                .toBodilessEntity()
        } catch (exception: HttpClientErrorException) {
            if (exception.statusCode == HttpStatus.CONFLICT) return
            if (exception.statusCode.value() in setOf(408, 429)) {
                throw AirflowTemporarilyUnavailableException("Airflow가 구매품목 수동 요청을 제한했습니다.", exception)
            }
            throw AirflowTriggerRejectedException(
                exception.statusCode.value(),
                "Airflow가 구매품목 수동 DAG 요청을 거부했습니다. status=${exception.statusCode.value()}",
                exception,
            )
        } catch (exception: HttpServerErrorException) {
            throw AirflowTemporarilyUnavailableException(
                "Airflow가 구매품목 수동 DAG 요청을 처리하지 못했습니다. status=${exception.statusCode.value()}",
                exception,
            )
        } catch (exception: ResourceAccessException) {
            throw AirflowTemporarilyUnavailableException("Airflow 구매품목 수동 DAG 요청에 연결할 수 없습니다.", exception)
        }
    }
}

class AirflowTemporarilyUnavailableException(
    message: String,
    cause: Throwable,
) : ManualCollectionTriggerTransientException(message, cause)

class AirflowTriggerRejectedException(
    statusCode: Int,
    message: String,
    cause: Throwable,
) : ManualCollectionTriggerPermanentException(statusCode, message, cause)

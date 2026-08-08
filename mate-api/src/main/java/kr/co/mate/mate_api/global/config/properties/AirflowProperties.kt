package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Backend가 수동 기초금액 수집 DAG를 실행할 때 사용하는 Airflow REST 설정이다. */
@ConfigurationProperties(prefix = "mate.api.airflow")
data class AirflowProperties(
    val baseUrl: String,
    val manualDagId: String,
    val purchaseItemManualDagId: String,
    val authToken: String,
    val connectTimeout: Duration,
    val readTimeout: Duration,
    val retryDelay: Long,
)

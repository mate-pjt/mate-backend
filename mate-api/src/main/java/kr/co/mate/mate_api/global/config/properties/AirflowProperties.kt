package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** Backend가 수동 기초금액 수집 DAG를 실행할 때 사용하는 Airflow REST 설정이다. */
@ConfigurationProperties(prefix = "mate.api.airflow")
data class AirflowProperties(
    val baseUrl: String = "",
    val manualDagId: String,
    val purchaseItemManualDagId: String,
    val authToken: String = "",
    val connectTimeout: Duration,
    val readTimeout: Duration,
    val retryDelay: Long,
    val enabled: Boolean = false,
) {
    init {
        if (enabled) {
            val uri = runCatching { URI(baseUrl) }.getOrNull()
            require(uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                "활성 Airflow에는 유효한 base-url이 필요합니다."
            }
            require(authToken.isNotBlank()) { "활성 Airflow에는 auth-token이 필요합니다." }
        }
    }

    /**
     * 구성 객체를 로그에 기록하더라도 인증 토큰과 내부 주소를 노출하지 않는다.
     * @return 활성 여부만 포함한 안전한 진단 문자열
     */
    override fun toString(): String = "AirflowProperties(enabled=$enabled, configuration=[REDACTED])"
}

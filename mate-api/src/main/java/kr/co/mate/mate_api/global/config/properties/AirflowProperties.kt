package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** Backend가 수동·범위 수집 DAG를 실행할 때 사용하는 Airflow 주소와 전용 서비스 계정이다. */
@ConfigurationProperties(prefix = "mate.api.airflow")
data class AirflowProperties(
    val baseUrl: String = "",
    val manualDagId: String,
    val purchaseItemManualDagId: String,
    val username: String = "",
    val password: String = "",
    val connectTimeout: Duration,
    val readTimeout: Duration,
    val retryDelay: Long,
    val enabled: Boolean = false,
) {
    init {
        // 0ms는 무제한이므로 변환 전에 범위를 확인한다. 큰 Duration도 toMillis overflow 없이 거절한다.
        val milliseconds = Duration.ofMillis(1)..Duration.ofMillis(Int.MAX_VALUE.toLong())
        require(connectTimeout in milliseconds) { "Airflow connect-timeout은 1ms 이상 Int.MAX_VALUE ms 이하여야 합니다." }
        require(readTimeout in milliseconds) { "Airflow read-timeout은 1ms 이상 Int.MAX_VALUE ms 이하여야 합니다." }
        if (enabled) {
            val uri = runCatching { URI(baseUrl) }.getOrNull()
            // 자격증명은 하나의 origin에만 전송한다. 평문 HTTP는 DNS 해석 없이 확인 가능한 loopback만 허용한다.
            require(
                uri != null &&
                    uri.scheme in setOf("http", "https") &&
                    !uri.host.isNullOrBlank() &&
                    uri.rawUserInfo == null &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    uri.rawPath in setOf("", "/") &&
                    (uri.port == -1 || uri.port in 1..65535) &&
                    (uri.scheme == "https" || uri.host in setOf("localhost", "127.0.0.1", "[::1]")),
            ) {
                "활성 Airflow에는 유효한 base-url이 필요합니다."
            }
            require(username.isNotBlank()) { "활성 Airflow에는 username이 필요합니다." }
            require(password.isNotBlank()) { "활성 Airflow에는 password가 필요합니다." }
        }
    }

    /**
     * 구성 객체를 로그에 기록하더라도 계정·비밀번호와 내부 주소를 노출하지 않는다.
     * @return 활성 여부만 포함한 안전한 진단 문자열
     */
    override fun toString(): String = "AirflowProperties(enabled=$enabled, configuration=[REDACTED])"
}

package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Airflow가 backend internal API를 호출할 때 사용하는 고정 shared secret 설정이다.
 *
 * local/dev에서는 token을 비워 E2E를 쉽게 만들고, 운영에서는 tokenRequired를 켜서 누락을 막는다.
 */
@ConfigurationProperties(prefix = "mate.internal-api")
data class InternalApiProperties(
    val ingestionToken: String = "",
    val tokenRequired: Boolean = false,
)

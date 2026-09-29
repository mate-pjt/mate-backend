package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Profile
import java.time.Duration

/** 운영 SES 전송의 목적 리전·설정 집합과 유한한 대기 시간을 검증한다. 자격 증명과 endpoint는 받지 않는다. */
@Profile("prod")
@ConfigurationProperties("mate.mail.ses")
class SesMailProperties(
    val region: String,
    val configurationSetName: String,
    val apiCallTimeout: Duration = Duration.ofSeconds(10),
    val apiCallAttemptTimeout: Duration = Duration.ofSeconds(8),
    val connectionTimeout: Duration = Duration.ofSeconds(2),
    val connectionAcquisitionTimeout: Duration = Duration.ofSeconds(1),
    val socketTimeout: Duration = Duration.ofSeconds(5),
) {
    init {
        require(region.isNotBlank()) { "SES region이 필요합니다." }
        require(configurationSetName.isNotBlank()) { "SES configuration-set-name이 필요합니다." }
        // 밀리초 미만은 HTTP client에서 무제한 대기로 바뀔 수 있어 허용하지 않는다.
        val timeouts = listOf(apiCallTimeout, apiCallAttemptTimeout, connectionTimeout, connectionAcquisitionTimeout, socketTimeout)
        require(timeouts.all { it >= Duration.ofMillis(1) && it <= Duration.ofMillis(Int.MAX_VALUE.toLong()) }) {
            "SES timeout은 1ms 이상이며 HTTP client가 표현할 수 있는 유한한 범위여야 합니다."
        }
        require(apiCallTimeout >= apiCallAttemptTimeout) { "SES 전체 timeout은 시도 timeout 이상이어야 합니다." }
        require(listOf(connectionTimeout, connectionAcquisitionTimeout, socketTimeout).all { it <= apiCallAttemptTimeout }) {
            "SES HTTP timeout은 시도 timeout 이하여야 합니다."
        }
    }

    /** @return 설정값을 포함하지 않는 고정된 진단 문자열 */
    override fun toString(): String = "SesMailProperties(values=[REDACTED])"
}

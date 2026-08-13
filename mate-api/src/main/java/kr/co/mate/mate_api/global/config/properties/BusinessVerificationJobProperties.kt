package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 공식 API 여러 호출을 감싸는 durable worker lease와 scheduler 실행 경계다. */
@ConfigurationProperties("mate.business-verification.job")
data class BusinessVerificationJobProperties(
    val schedulerEnabled: Boolean = true,
    val leaseDuration: Duration = Duration.ofMinutes(5),
    val fixedDelay: Duration = Duration.ofSeconds(1),
    val lockAtLeastFor: Duration = Duration.ofMillis(100),
    val lockAtMostFor: Duration = Duration.ofMinutes(6),
) {
    init {
        require(leaseDuration.isPositive()) { "공식 검증 lease는 양수여야 합니다." }
        require(fixedDelay.isPositive()) { "공식 검증 scheduler 주기는 양수여야 합니다." }
        require(lockAtLeastFor.isPositive() && lockAtLeastFor <= lockAtMostFor) {
            "공식 검증 scheduler lock 범위가 올바르지 않습니다."
        }
        require(lockAtMostFor > leaseDuration) { "공식 검증 scheduler lock 최대시간은 lease보다 길어야 합니다." }
    }
}

private fun Duration.isPositive(): Boolean = !isZero && !isNegative

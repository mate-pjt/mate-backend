package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 번호-only connection의 나라장터 보강 worker lease와 scheduler 실행 경계다. */
@ConfigurationProperties("mate.account-business-connection.enrichment-job")
data class AccountBusinessConnectionEnrichmentJobProperties(
    val schedulerEnabled: Boolean = true,
    val leaseDuration: Duration = Duration.ofMinutes(5),
    val fixedDelay: Duration = Duration.ofSeconds(1),
    val lockAtLeastFor: Duration = Duration.ofMillis(100),
    val lockAtMostFor: Duration = Duration.ofMinutes(6),
) {
    init {
        require(leaseDuration.isPositive() && leaseDuration <= Duration.ofMinutes(5)) {
            "사업자 연결 보강 lease는 5분 이하 양수여야 합니다."
        }
        require(fixedDelay.isPositive()) { "사업자 연결 보강 scheduler 주기는 양수여야 합니다." }
        require(lockAtLeastFor.isPositive() && lockAtLeastFor <= lockAtMostFor) {
            "사업자 연결 보강 scheduler lock 범위가 올바르지 않습니다."
        }
        require(lockAtMostFor > leaseDuration) { "사업자 연결 보강 scheduler lock 최대시간은 lease보다 길어야 합니다." }
    }
}

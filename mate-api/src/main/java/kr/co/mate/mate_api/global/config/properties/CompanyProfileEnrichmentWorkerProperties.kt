package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** profile enrichment step worker의 tick과 lease 실행 경계다. */
@ConfigurationProperties("mate.company-profile.enrichment-worker")
data class CompanyProfileEnrichmentWorkerProperties(
    val schedulerEnabled: Boolean = true,
    val fixedDelay: Duration = Duration.ofSeconds(1),
    val leaseDuration: Duration = Duration.ofSeconds(30),
    val lockAtLeastFor: Duration = Duration.ofMillis(100),
    val lockAtMostFor: Duration = Duration.ofMinutes(1),
) {
    init {
        require(fixedDelay.isPositive()) { "회사 프로필 보강 scheduler 주기는 양수여야 합니다." }
        require(leaseDuration.isPositive() && leaseDuration <= Duration.ofMinutes(1)) {
            "회사 프로필 보강 lease는 1분 이하 양수여야 합니다."
        }
        require(lockAtLeastFor.isPositive() && lockAtLeastFor <= lockAtMostFor) {
            "회사 프로필 보강 scheduler lock 범위가 올바르지 않습니다."
        }
        require(lockAtMostFor > leaseDuration) { "회사 프로필 보강 scheduler lock 최대시간은 lease보다 길어야 합니다." }
    }
}

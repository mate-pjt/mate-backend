package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** report projection fan-out worker의 bounded page와 lease 실행 경계다. */
@ConfigurationProperties("mate.company-profile.report-projection-worker")
data class CompanyProfileReportProjectionWorkerProperties(
    val schedulerEnabled: Boolean = true,
    val fixedDelay: Duration = Duration.ofSeconds(1),
    val leaseDuration: Duration = Duration.ofSeconds(30),
    val pageSize: Int = 50,
    val lockAtLeastFor: Duration = Duration.ofMillis(100),
    val lockAtMostFor: Duration = Duration.ofMinutes(1),
) {
    init {
        require(fixedDelay.isPositive()) { "보고서 projection scheduler 주기는 양수여야 합니다." }
        require(leaseDuration.isPositive() && leaseDuration <= Duration.ofMinutes(1)) {
            "보고서 projection lease는 1분 이하 양수여야 합니다."
        }
        require(pageSize in 1..MAX_PAGE_SIZE) { "보고서 projection page 크기는 1..$MAX_PAGE_SIZE 범위여야 합니다." }
        require(lockAtLeastFor.isPositive() && lockAtLeastFor <= lockAtMostFor) {
            "보고서 projection scheduler lock 범위가 올바르지 않습니다."
        }
        require(lockAtMostFor > leaseDuration) { "보고서 projection scheduler lock 최대시간은 lease보다 길어야 합니다." }
    }

    private companion object {
        const val MAX_PAGE_SIZE = 200
    }
}

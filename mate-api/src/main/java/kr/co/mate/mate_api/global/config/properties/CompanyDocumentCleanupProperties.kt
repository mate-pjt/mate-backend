package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.time.OffsetDateTime

/** 만료 문서 purge의 durable lease, 무제한 재시도와 scheduler 경계를 설정한다. */
@ConfigurationProperties("mate.company-document.cleanup")
class CompanyDocumentCleanupProperties(
    val schedulerEnabled: Boolean = true,
    val leaseDuration: Duration = Duration.ofMinutes(10),
    val fixedDelay: Duration = Duration.ofMinutes(1),
    val lockAtLeastFor: Duration = Duration.ofMillis(100),
    val lockAtMostFor: Duration = Duration.ofMinutes(15),
    val firstRetryDelay: Duration = Duration.ofMinutes(1),
    val secondRetryDelay: Duration = Duration.ofMinutes(5),
    val thirdRetryDelay: Duration = Duration.ofMinutes(15),
    val fourthRetryDelay: Duration = Duration.ofHours(1),
    val fifthRetryDelay: Duration = Duration.ofHours(6),
    val retryDelayCap: Duration = Duration.ofHours(24),
) {
    private val retryDelays =
        listOf(firstRetryDelay, secondRetryDelay, thirdRetryDelay, fourthRetryDelay, fifthRetryDelay, retryDelayCap)

    init {
        require(leaseDuration.isPositive) { "회사 문서 cleanup lease는 양수여야 합니다." }
        require(fixedDelay.isPositive) { "회사 문서 cleanup scheduler 주기는 양수여야 합니다." }
        require(lockAtLeastFor.isPositive && lockAtLeastFor <= lockAtMostFor) {
            "회사 문서 cleanup scheduler lock 범위가 올바르지 않습니다."
        }
        require(retryDelays.all { it.isPositive } && retryDelays.zipWithNext().all { (a, b) -> a <= b }) {
            "회사 문서 cleanup 재시도 간격은 양수이며 감소하지 않아야 합니다."
        }
    }

    /** 시도 횟수가 설정 구간을 넘으면 24시간 간격으로 계속 재시도한다. */
    fun nextRetryAt(
        attemptCount: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime {
        require(attemptCount >= 1) { "회사 문서 cleanup 시도 횟수는 1 이상이어야 합니다." }
        return failedAt.plus(retryDelays[(attemptCount - 1).coerceAtMost(retryDelays.lastIndex)])
    }
}

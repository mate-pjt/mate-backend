package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 이 기능의 시간·묶음 한도의 단일 원본이다. Duration은 단위 있는 값, Millis는 정수 밀리초다. */
@ConfigurationProperties("mate.admin-notification")
data class AdminNotificationProperties(
    val schedulerEnabled: Boolean = true,
    val fixedDelay: Duration = Duration.ofSeconds(10),
    val lockAtLeastFor: Duration = Duration.ofSeconds(1),
    val lockAtMostFor: Duration = Duration.ofMinutes(5),
    val candidateLimit: Int = 50,
    val recipientBatchSize: Int = 200,
    val runBudgetMillis: Long = 20_000,
    val transactionTimeoutMillis: Long = 10_000,
    val lockTimeoutMillis: Long = 2_000,
    val claimLease: Duration = Duration.ofSeconds(60),
) {
    init {
        require(candidateLimit in 1..50 && recipientBatchSize in 1..200) { "관리자 알림 묶음 한도가 유효하지 않습니다." }
        require(runBudgetMillis in 1..Int.MAX_VALUE.toLong()) { "실행 예산은 양의 Int32 밀리초여야 합니다." }
        require(transactionTimeoutMillis in 1..runBudgetMillis && lockTimeoutMillis in 1..transactionTimeoutMillis) {
            "잠금 한도는 거래 한도 이하, 거래 한도는 실행 예산 이하여야 합니다."
        }
        require(fixedDelay >= Duration.ofMillis(1) && lockAtLeastFor >= Duration.ofMillis(1)) { "실행 간격과 최소 잠금은 양수여야 합니다." }
        // 예산이 끝나도 이미 확보한 묶음의 전달과 실패 기록을 각각 한 거래 안에서 마무리할 여유를 둔다.
        val finishingMillis = runBudgetMillis + 2 * transactionTimeoutMillis
        require(claimLease > Duration.ofMillis(finishingMillis)) { "처리권은 실행 예산과 전달·복구 거래 여유보다 길어야 합니다." }
        require(lockAtMostFor > Duration.ofMillis(finishingMillis) && lockAtMostFor > lockAtLeastFor) {
            "최대 실행 잠금은 실행 및 마무리 거래 여유보다 길어야 합니다."
        }
    }
}

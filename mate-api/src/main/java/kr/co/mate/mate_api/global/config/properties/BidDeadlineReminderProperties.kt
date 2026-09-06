package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 자동 실행 간격과 서버 간 잠금 시간은 Duration으로 받으며 설정에는 10s, 5m처럼 단위를 붙인다.
 * 이름이 Millis로 끝나는 값은 직접 실행에도 적용할 경과시간·DB 대기 한도이며 정수 밀리초로 받는다.
 * DB 실행·잠금 대기 제한은 각 트랜잭션 안에만 적용한다.
 */
@ConfigurationProperties("mate.bid-deadline-reminder")
data class BidDeadlineReminderProperties(
    val schedulerEnabled: Boolean = true,
    val fixedDelay: Duration = Duration.ofSeconds(10),
    val lockAtLeastFor: Duration = Duration.ofSeconds(1),
    val lockAtMostFor: Duration = Duration.ofMinutes(5),
    val candidateLimit: Int = 50,
    val recipientBatchSize: Int = 200,
    val runBudgetMillis: Long = 20_000,
    val transactionTimeoutMillis: Long = 10_000,
    val lockTimeoutMillis: Long = 2_000,
) {
    init {
        require(fixedDelay >= Duration.ofMillis(1) && lockAtLeastFor >= Duration.ofMillis(1)) {
            "마감 알림 실행 간격과 최소 잠금 시간은 1밀리초 이상이어야 합니다."
        }
        require(lockAtLeastFor < lockAtMostFor) { "최소 잠금 시간은 최대 잠금 시간보다 짧아야 합니다." }
        require(candidateLimit in 1..50 && recipientBatchSize in 1..200) { "마감 알림 후보·수신자 batch가 허용 범위를 벗어났습니다." }
        require(runBudgetMillis in 1..Int.MAX_VALUE.toLong()) { "마감 알림 실행 예산은 양의 Int32 밀리초여야 합니다." }
        require(transactionTimeoutMillis in 1..runBudgetMillis && lockTimeoutMillis in 1..transactionTimeoutMillis) {
            "잠금 제한은 transaction 제한 이하, transaction 제한은 실행 예산 이하여야 합니다."
        }
        // 정상 실행과 마지막 저장 묶음의 종료 여유를 둔다. 연결·커밋 지연이나 잠금 만료가 작업을 강제로 끝내지는 않는다.
        require(lockAtMostFor > Duration.ofMillis(runBudgetMillis + transactionTimeoutMillis)) {
            "최대 잠금 시간은 실행 예산과 단일 트랜잭션 제한의 합보다 길어야 합니다."
        }
    }
}

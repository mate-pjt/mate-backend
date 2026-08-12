package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.scheduling.support.CronExpression
import java.time.Duration
import java.time.ZoneId

/** 인증 상태 전이와 보존기간 삭제 scheduler의 실행 상한과 시간 기준을 바인딩한다. */
@ConfigurationProperties(prefix = "mate.auth.cleanup")
class AuthenticationCleanupProperties(
    val cron: String,
    val zone: String,
    val batchSize: Int,
    val maxBatchesPerRun: Int,
    val pendingSendTimeout: Duration,
    val challengeRetention: Duration,
    val counterRetention: Duration,
    val sessionRetention: Duration,
    val lockAtLeastFor: Duration,
    val lockAtMostFor: Duration,
) {
    init {
        runCatching { CronExpression.parse(cron) }
            .getOrElse { throw IllegalArgumentException("인증 cleanup cron 표현식이 올바르지 않습니다.", it) }
        runCatching { ZoneId.of(zone) }
            .getOrElse { throw IllegalArgumentException("인증 cleanup timezone이 올바르지 않습니다.", it) }
        require(batchSize in 1..1000) { "인증 cleanup batch-size는 1..1000이어야 합니다." }
        require(maxBatchesPerRun in 1..100) { "인증 cleanup max-batches-per-run은 1..100이어야 합니다." }
        listOf(
            "pending-send-timeout" to pendingSendTimeout,
            "challenge-retention" to challengeRetention,
            "counter-retention" to counterRetention,
            "session-retention" to sessionRetention,
            "lock-at-least-for" to lockAtLeastFor,
            "lock-at-most-for" to lockAtMostFor,
        ).forEach { (name, duration) ->
            require(!duration.isZero && !duration.isNegative) { "인증 cleanup ${name}은 양수여야 합니다." }
        }
        require(lockAtLeastFor <= lockAtMostFor) {
            "인증 cleanup lock-at-least-for는 lock-at-most-for보다 클 수 없습니다."
        }
    }

    /** 설정 전체가 출력돼도 운영 주기를 제외한 별도 비밀값은 없음을 명시한다. */
    override fun toString(): String =
        "AuthenticationCleanupProperties(cron=$cron, zone=$zone, batchSize=$batchSize, maxBatchesPerRun=$maxBatchesPerRun)"
}

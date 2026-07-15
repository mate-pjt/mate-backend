package kr.co.mate.mate_api.global.config.properties

import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated
import java.time.Duration

/**
 * 나라장터 원문 공통 Job의 비동기 처리, 재시도, 복구 작업에서 함께 사용하는 설정이다.
 */
@Validated
@ConfigurationProperties(prefix = "mate.source-payload")
data class SourcePayloadProperties(
    @field:Min(1)
    val asyncConcurrency: Int = 4,
    @field:Min(1)
    val asyncQueueCapacity: Int = 100,
    val processingTimeout: Duration = Duration.ofMinutes(5),
    val retryDelay: Duration = Duration.ofMinutes(1),
    @field:Min(1)
    val maxProcessingAttempts: Int = 3,
    val recoveryFixedDelay: Duration = Duration.ofMinutes(1),
    @field:Min(1)
    val recoveryBatchSize: Int = 100,
    val recoveryLockAtLeastFor: Duration = Duration.ofSeconds(5),
    val recoveryLockAtMostFor: Duration = Duration.ofMinutes(5),
) {
    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "processingTimeout must be positive")
    fun isProcessingTimeoutPositive(): Boolean = processingTimeout > Duration.ZERO

    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "retryDelay must be positive")
    fun isRetryDelayPositive(): Boolean = retryDelay > Duration.ZERO

    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "recoveryFixedDelay must be positive")
    fun isRecoveryFixedDelayPositive(): Boolean = recoveryFixedDelay > Duration.ZERO

    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "recoveryLockAtLeastFor must be positive")
    fun isRecoveryLockAtLeastForPositive(): Boolean = recoveryLockAtLeastFor > Duration.ZERO

    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "recoveryLockAtMostFor must be positive")
    fun isRecoveryLockAtMostForPositive(): Boolean = recoveryLockAtMostFor > Duration.ZERO

    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "recoveryLockAtMostFor must be greater than or equal to recoveryLockAtLeastFor")
    fun isRecoveryLockRangeValid(): Boolean = recoveryLockAtMostFor >= recoveryLockAtLeastFor
}

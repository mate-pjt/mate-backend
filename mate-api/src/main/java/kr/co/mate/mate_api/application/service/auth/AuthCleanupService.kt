package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthCleanupResult
import kr.co.mate.mate_api.application.port.input.auth.AuthCleanupUseCase
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthCleanupBatchResult
import kr.co.mate.mate_api.global.config.properties.AuthenticationCleanupProperties
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 독립 commit되는 bounded batch를 backlog 여부와 실행 상한에 따라 반복하고 누적 결과를 만든다. */
@Service
class AuthCleanupService(
    private val transactions: AuthCleanupTransactionService,
    private val properties: AuthenticationCleanupProperties,
    private val clock: Clock,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : AuthCleanupUseCase {
    /** 실행 시작 시각을 한 번 고정하고 모든 작업이 batchSize 미만이거나 최대 batch 수에 도달할 때까지 반복한다. */
    override fun cleanup(): AuthCleanupResult {
        val now = OffsetDateTime.now(clock)
        val command =
            AuthCleanupBatchCommand(
                now = now,
                oauthRetentionCutoff = now.minus(properties.oauthRetention),
                socialSignupRetentionCutoff = now.minus(properties.socialSignupRetention),
                sessionRetentionCutoff = now.minus(properties.sessionRetention),
                batchSize = properties.batchSize,
            )
        var totals = AuthCleanupBatchResult.ZERO
        var executedBatches = 0
        var backlog = false
        while (executedBatches < properties.maxBatchesPerRun) {
            val batch = transactions.cleanupBatch(command)
            executedBatches += 1
            totals += batch
            backlog = batch.mayHaveBacklog(properties.batchSize)
            if (!backlog) break
        }
        val result =
            totals.toRunResult(
                executedBatches = executedBatches,
                maxBatchesReached = backlog && executedBatches == properties.maxBatchesPerRun,
            )
        auditPort.record(AuthenticationAuditEvent.CleanupCompleted(result))
        return result
    }

    /** cleanup 예외의 메시지나 command 없이 안전한 오류 유형만 audit adapter로 전달한다. */
    override fun recordFailure(errorType: String) {
        auditPort.record(AuthenticationAuditEvent.CleanupFailed(errorType))
    }

    /** commit된 두 batch의 작업별 처리 건수를 합산한다. */
    private operator fun AuthCleanupBatchResult.plus(other: AuthCleanupBatchResult): AuthCleanupBatchResult =
        AuthCleanupBatchResult(
            expiredPendingOAuthDeleted + other.expiredPendingOAuthDeleted,
            expiredClaimedOAuthFailed + other.expiredClaimedOAuthFailed,
            retainedOAuthDeleted + other.retainedOAuthDeleted,
            expiredSocialSignupsFailed + other.expiredSocialSignupsFailed,
            retainedSocialSignupsDeleted + other.retainedSocialSignupsDeleted,
            expiredSessionsRevoked + other.expiredSessionsRevoked,
            sessionsDeleted + other.sessionsDeleted,
        )

    /** 누적 persistence 결과에 scheduler 운영 판단용 실행 횟수와 상한 도달 여부를 더한다. */
    private fun AuthCleanupBatchResult.toRunResult(
        executedBatches: Int,
        maxBatchesReached: Boolean,
    ): AuthCleanupResult =
        AuthCleanupResult(
            executedBatches,
            maxBatchesReached,
            expiredPendingOAuthDeleted,
            expiredClaimedOAuthFailed,
            retainedOAuthDeleted,
            expiredSocialSignupsFailed,
            retainedSocialSignupsDeleted,
            expiredSessionsRevoked,
            sessionsDeleted,
        )
}

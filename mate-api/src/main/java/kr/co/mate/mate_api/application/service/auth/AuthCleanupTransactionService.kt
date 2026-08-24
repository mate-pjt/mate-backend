package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthCleanupBatchResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** cleanup batch 하나의 OAuth·소셜 가입·session 작업을 같은 transaction 경계로 묶는다. */
@Service
class AuthCleanupTransactionService(
    private val cleanupPort: AuthCleanupPort,
) {
    /** 만료 전이 후 retention 삭제와 session 정리를 실행하며 어느 단계든 실패하면 현재 batch 전체를 rollback한다. */
    @Transactional
    fun cleanupBatch(command: AuthCleanupBatchCommand): AuthCleanupBatchResult =
        AuthCleanupBatchResult(
            expiredPendingOAuthDeleted = cleanupPort.deleteExpiredPendingOAuth(command),
            expiredClaimedOAuthFailed = cleanupPort.failExpiredClaimedOAuth(command),
            retainedOAuthDeleted = cleanupPort.deleteRetainedOAuth(command),
            expiredSocialSignupsFailed = cleanupPort.failExpiredSocialSignups(command),
            retainedSocialSignupsDeleted = cleanupPort.deleteRetainedSocialSignups(command),
            expiredSessionsRevoked = cleanupPort.revokeExpiredSessions(command),
            sessionsDeleted = cleanupPort.deleteRetainedSessions(command),
        )
}

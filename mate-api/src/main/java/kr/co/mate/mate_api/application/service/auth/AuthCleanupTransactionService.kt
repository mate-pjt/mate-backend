package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthCleanupPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthCleanupBatchResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** cleanup batch 하나의 일곱 작업을 같은 transaction commit 또는 rollback 경계로 묶는다. */
@Service
class AuthCleanupTransactionService(
    private val cleanupPort: AuthCleanupPort,
) {
    /** FK 안전성을 포함한 승인 순서로 일곱 작업을 실행하고 어느 단계든 실패하면 현재 batch 전체를 rollback한다. */
    @Transactional
    fun cleanupBatch(command: AuthCleanupBatchCommand): AuthCleanupBatchResult =
        AuthCleanupBatchResult(
            stalePendingFailed = cleanupPort.failStalePending(command),
            expiredChallenges = cleanupPort.expireSentChallenges(command),
            expiredSessionsRevoked = cleanupPort.revokeExpiredSessions(command),
            grantsDeleted = cleanupPort.deleteRetainedGrants(command),
            challengesDeleted = cleanupPort.deleteRetainedChallenges(command),
            countersDeleted = cleanupPort.deleteRetainedCounters(command),
            sessionsDeleted = cleanupPort.deleteRetainedSessions(command),
        )
}

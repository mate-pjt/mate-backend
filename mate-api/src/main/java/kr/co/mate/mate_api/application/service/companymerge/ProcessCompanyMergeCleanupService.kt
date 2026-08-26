package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ProcessCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupCompletion
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCleanupRetryPolicy
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@Service
class ProcessCompanyMergeCleanupService(
    private val persistence: CompanyMergeCleanupPersistencePort,
    private val clock: Clock,
) : ProcessCompanyMergeCleanupUseCase {
    private val retryPolicy = CompanyMergeCleanupRetryPolicy()

    override fun processNext(): Boolean {
        val claimedAt = now()
        // worker마다 임의 소유자를 만들고 5분 lease로 작업 하나만 가져와 중복 정리를 막는다.
        val claim =
            persistence.claimNext(
                ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), claimedAt, claimedAt.plus(LEASE_DURATION)),
            ) ?: return false
        return try {
            when (persistence.complete(claim, now())) {
                CompanyMergeCleanupCompletion.COMPLETED,
                CompanyMergeCleanupCompletion.LOST_LEASE,
                -> true
                CompanyMergeCleanupCompletion.DOCUMENTS_PENDING -> {
                    // 문서 purge가 끝나지 않았으면 현재 시도 횟수에 맞는 다음 실행 시각을 저장한다.
                    retry(claim)
                    true
                }
            }
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "COMPANY_MERGE_CLEANUP_ATTEMPT_FAILED",
                "회사 합치기 정리 시도가 실패했습니다. exceptionType=${exception::class.simpleName}",
            )
            // Backend가 재시작되어도 DB에 남은 다음 시도 시각부터 다시 처리할 수 있게 한다.
            retry(claim)
            true
        }
    }

    private fun retry(claim: CompanyMergeCleanupClaim) {
        val failedAt = now()
        persistence.markRetry(
            RetryCompanyMergeCleanupCommand(
                claim.jobId,
                claim.leaseOwner,
                claim.attemptCount,
                failedAt,
                retryPolicy.nextAttemptAt(claim.attemptCount, failedAt),
            ),
        )
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private companion object {
        val LEASE_DURATION: Duration = Duration.ofMinutes(5)
        val log = LoggerFactory.getLogger(ProcessCompanyMergeCleanupService::class.java)
    }
}

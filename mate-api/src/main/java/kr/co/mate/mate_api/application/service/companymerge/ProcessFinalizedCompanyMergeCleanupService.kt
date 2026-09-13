package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ProcessFinalizedCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupPort
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupPolicy
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** Clock 기준으로 claim·준비·완료를 별도 저장 경계에 넘기고 실패한 단계만 재시도한다. */
@Service
class ProcessFinalizedCompanyMergeCleanupService(
    private val persistence: FinalizedCompanyMergeCleanupPort,
    private val clock: Clock,
) : ProcessFinalizedCompanyMergeCleanupUseCase {
    private val policy = FinalizedCompanyMergeCleanupPolicy()

    override fun processNext(): Boolean {
        val startedAt = OffsetDateTime.now(clock)
        // 작업만 먼저 선점하고 transaction을 끝내 회사 잠금을 기다리는 동안 역순 job 잠금을 만들지 않는다.
        val claim =
            persistence.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), startedAt, startedAt.plusMinutes(5))) ?: return false
        try {
            val prepared = persistence.prepare(claim, OffsetDateTime.now(clock))
            // 문서 예약이 끝난 경우에만 별도 transaction에서 실제 문서 파기와 DB 완료를 확인한다.
            val result =
                if (prepared ==
                    FinalizedCompanyMergeCleanupResult.Prepared
                ) {
                    persistence.complete(claim, OffsetDateTime.now(clock))
                } else {
                    prepared
                }
            if (result is FinalizedCompanyMergeCleanupResult.Deferred) retry(claim, result.reason)
        } catch (_: RuntimeException) {
            // 파일 경로나 예외 원문을 남기지 않고 해당 job만 나중에 재검사한다.
            retry(claim, FinalizedCompanyMergeCleanupFailure.PERSISTENCE_FAILURE)
        }
        return true
    }

    /** 실패한 transaction이 끝난 뒤 다음 시각을 저장한다. retry 저장마저 실패하면 기존 lease 만료로 복구한다. */
    private fun retry(
        claim: CompanyMergeCleanupClaim,
        reason: FinalizedCompanyMergeCleanupFailure,
    ) {
        val failedAt = OffsetDateTime.now(clock)
        try {
            persistence.markRetry(
                RetryCompanyMergeCleanupCommand(
                    claim.jobId,
                    claim.leaseOwner,
                    claim.attemptCount,
                    failedAt,
                    policy.nextAttemptAt(reason, claim.attemptCount, failedAt),
                ),
                reason,
            )
        } catch (_: RuntimeException) {
            AppLog.error(log, "FINALIZED_CLEANUP_RETRY_FAILED", "성공 정리 재시도 저장 실패 jobId=${claim.jobId}, caseId=${claim.caseId}")
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(ProcessFinalizedCompanyMergeCleanupService::class.java)
    }
}

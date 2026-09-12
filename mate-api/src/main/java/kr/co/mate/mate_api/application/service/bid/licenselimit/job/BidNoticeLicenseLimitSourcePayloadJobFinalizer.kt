package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 면허제한 결과와 공통 Job 상태를 하나의 짧은 transaction에서 확정한다. */
@Service
class BidNoticeLicenseLimitSourcePayloadJobFinalizer(
    private val normalizationCoordinator: BidNoticeLicenseLimitNormalizationCoordinator,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 상위 처리권을 먼저 잠근 뒤 정규화 결과와 job 종료를 같은 transaction에 기록한다.
     * @param claim 원래 worker token과 bound 처리권이다.
     * @param preparedResult transaction 밖에서 해석한 typed 결과다.
     * @return token이 이미 끝났으면 false, 같은 권한으로 저장했으면 true다.
     * @throws kr.co.mate.mate_api.global.exception.MateException owner·원문 연결 거절은 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeLicenseLimitSourcePayloadPreparedResult,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        writeGuard.verifyDetailPrepared(
            guard,
            preparedResult.payloadType,
            (preparedResult as? BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize)?.command?.sourcePayloadId,
        )

        val completion =
            when (preparedResult) {
                is BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize -> finalizeNormalize(claim, preparedResult)
                is BidNoticeLicenseLimitSourcePayloadPreparedResult.BatchFailure ->
                    NaraSourcePayloadJobCompleteCommand(
                        jobId = claim.jobId,
                        processingToken = claim.processingToken,
                        status = NaraSourcePayloadJobStatus.FAILED,
                        itemCount = preparedResult.itemCount,
                        succeededItemCount = 0,
                        failedItemCount = preparedResult.itemCount,
                        excludedItemCount = 0,
                        completedAt = preparedResult.processedAt,
                        errorMessage = preparedResult.errorMessage,
                    )
            }

        check(processingJobPort.complete(completion)) {
            "잠근 면허제한 원문 처리 Job을 완료 상태로 저장할 수 없습니다. jobId=${claim.jobId}"
        }
        writeGuard.finish(guard)
        return true
    }

    private fun finalizeNormalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize,
    ): NaraSourcePayloadJobCompleteCommand {
        val normalized = normalizationCoordinator.normalize(preparedResult.command)
        val excludedItemCount = normalized.itemCount - normalized.succeededItemCount - normalized.failedItemCount
        if (
            excludedItemCount < 0 ||
            (preparedResult.requestScope == BidNoticeLicenseLimitRequestScope.BID_NOTICE && excludedItemCount != 0)
        ) {
            throw NaraSourcePayloadJobPermanentException(
                "면허제한 처리 건수 합계가 원문 범위와 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, sourcePayloadId=${normalized.sourcePayloadId}, " +
                    "itemCount=${normalized.itemCount}, succeededItemCount=${normalized.succeededItemCount}, " +
                    "failedItemCount=${normalized.failedItemCount}, excludedItemCount=$excludedItemCount",
            )
        }
        return NaraSourcePayloadJobCompleteCommand(
            jobId = claim.jobId,
            processingToken = claim.processingToken,
            status = completedStatus(normalized.succeededItemCount, normalized.failedItemCount),
            itemCount = normalized.itemCount,
            succeededItemCount = normalized.succeededItemCount,
            failedItemCount = normalized.failedItemCount,
            excludedItemCount = excludedItemCount,
            completedAt = preparedResult.command.normalizedAt,
        )
    }

    private fun completedStatus(
        succeededItemCount: Int,
        failedItemCount: Int,
    ): NaraSourcePayloadJobStatus =
        when {
            failedItemCount == 0 -> NaraSourcePayloadJobStatus.PROCESSED
            succeededItemCount == 0 -> NaraSourcePayloadJobStatus.FAILED
            else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
        }
}

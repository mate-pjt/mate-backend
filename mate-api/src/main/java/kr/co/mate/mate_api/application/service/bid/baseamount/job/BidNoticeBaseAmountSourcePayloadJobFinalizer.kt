package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 기초금액/A 결과와 공통 Job 상태를 같은 짧은 transaction에서 확정한다. */
@Service
class BidNoticeBaseAmountSourcePayloadJobFinalizer(
    private val sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeBaseAmountSourcePayloadPreparedResult,
    ): Boolean {
        processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        val completion =
            when (preparedResult) {
                is BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure ->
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

                is BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize -> {
                    val normalized = sourcePayloadPort.normalize(preparedResult.command)
                    validateCounts(
                        normalized.itemCount,
                        normalized.succeededItemCount,
                        normalized.failedItemCount,
                        normalized.excludedItemCount,
                    )
                    NaraSourcePayloadJobCompleteCommand(
                        jobId = claim.jobId,
                        processingToken = claim.processingToken,
                        status = completedStatus(normalized.succeededItemCount, normalized.failedItemCount),
                        itemCount = normalized.itemCount,
                        succeededItemCount = normalized.succeededItemCount,
                        failedItemCount = normalized.failedItemCount,
                        excludedItemCount = normalized.excludedItemCount,
                        completedAt = preparedResult.command.normalizedAt,
                    )
                }
            }
        check(processingJobPort.complete(completion)) {
            "잠근 기초금액 원문 처리 Job을 완료 상태로 저장할 수 없습니다. jobId=${claim.jobId}"
        }
        return true
    }

    private fun validateCounts(
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
    ) {
        if (itemCount != succeededItemCount + failedItemCount + excludedItemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "기초금액 처리 건수 합계가 원문과 일치하지 않습니다. " +
                    "itemCount=$itemCount, succeeded=$succeededItemCount, failed=$failedItemCount, excluded=$excludedItemCount",
            )
        }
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

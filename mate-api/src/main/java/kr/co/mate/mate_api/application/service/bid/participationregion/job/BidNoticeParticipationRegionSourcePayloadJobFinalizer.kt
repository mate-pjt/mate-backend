package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 참가가능지역 결과와 공통 Job 완료 상태를 하나의 짧은 transaction에서 확정한다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadJobFinalizer(
    private val sourcePayloadPort: BidNoticeParticipationRegionSourcePayloadPort,
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 현재 token이 유효한 Job row를 먼저 잠근 뒤 참가가능지역 결과와 Job 완료를 함께 저장한다.
     *
     * 어느 DB 쓰기든 실패하면 transaction 전체가 rollback되며 coordinator가 별도 transaction으로 재시도 상태를 기록한다.
     * 처리권 거절은 기술 실패로 기록하지 않고 그대로 전파한다.
     * @param claim 원래 token과 bound owner다. 상위 처리권을 job보다 먼저 잠근다.
     * @param preparedResult transaction 밖의 typed 해석 결과다.
     * @return 이미 종료한 token은 false, 현재 처리권으로 저장하면 true다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: BidNoticeParticipationRegionSourcePayloadPreparedResult,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        writeGuard.verifyDetailPrepared(
            guard,
            preparedResult.payloadType,
            (preparedResult as? BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize)?.command?.sourcePayloadId,
        )

        val completion =
            when (preparedResult) {
                is BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize -> {
                    val normalized = sourcePayloadPort.normalize(preparedResult.command)
                    val excludedItemCount = normalized.itemCount - normalized.succeededItemCount - normalized.failedItemCount
                    if (excludedItemCount < 0) {
                        val message =
                            "참가가능지역 처리 건수 합계가 원문 item 수보다 큽니다. " +
                                "jobId=${claim.jobId}, sourcePayloadId=${normalized.sourcePayloadId}, " +
                                "itemCount=${normalized.itemCount}, succeededItemCount=${normalized.succeededItemCount}, " +
                                "failedItemCount=${normalized.failedItemCount}, excludedItemCount=$excludedItemCount"
                        AppLog.error(log, "PARTICIPATION_REGION_INVALID_PROCESSING_COUNTS", message)
                        throw NaraSourcePayloadJobPermanentException(message)
                    }

                    NaraSourcePayloadJobCompleteCommand(
                        jobId = claim.jobId,
                        processingToken = claim.processingToken,
                        status = normalized.toJobStatus(),
                        itemCount = normalized.itemCount,
                        succeededItemCount = normalized.succeededItemCount,
                        failedItemCount = normalized.failedItemCount,
                        excludedItemCount = excludedItemCount,
                        completedAt = preparedResult.command.normalizedAt,
                    )
                }
                is BidNoticeParticipationRegionSourcePayloadPreparedResult.BatchFailure -> {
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
            }

        check(processingJobPort.complete(completion)) {
            "잠근 나라장터 원문 처리 Job을 완료 상태로 저장할 수 없습니다. jobId=${claim.jobId}"
        }
        writeGuard.finish(guard)
        return true
    }

    private fun BidNoticeParticipationRegionNormalizeResult.toJobStatus(): NaraSourcePayloadJobStatus =
        when {
            failedItemCount == 0 -> NaraSourcePayloadJobStatus.PROCESSED
            succeededItemCount == 0 -> NaraSourcePayloadJobStatus.FAILED
            else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
        }

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeParticipationRegionSourcePayloadJobFinalizer::class.java)
    }
}

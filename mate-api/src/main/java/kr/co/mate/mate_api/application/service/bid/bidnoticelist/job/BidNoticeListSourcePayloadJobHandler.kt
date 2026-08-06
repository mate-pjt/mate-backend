package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Service

/** 공고 목록 원문을 준비하고 token 기반 결과 확정기로 넘기는 공통 Job handler다. */
@Service
class BidNoticeListSourcePayloadJobHandler(
    private val sourcePayloadPort: BidNoticeListSourcePayloadPort,
    private val preparationService: BidNoticeListSourcePayloadPreparationService,
    private val finalizer: BidNoticeListSourcePayloadJobFinalizer,
) : NaraSourcePayloadJobHandler {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BID_NOTICE_LIST

    override fun prepare(claim: NaraSourcePayloadJobClaimResult): BidNoticeListSourcePayloadPreparedResult {
        val sourcePayload =
            sourcePayloadPort.findByProcessingJobId(claim.jobId)
                ?: throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문 처리 Job과 연결된 원문 JSON을 찾을 수 없습니다. jobId=${claim.jobId}",
                )
        return preparationService.prepare(sourcePayload, validatedBusinessType(claim, sourcePayload))
    }

    override fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean {
        val bidNoticeResult =
            preparedResult as? BidNoticeListSourcePayloadPreparedResult
                ?: throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 handler가 다른 종류의 준비 결과를 받았습니다. payloadType=${preparedResult.payloadType}",
                )
        return finalizer.finalize(claim, bidNoticeResult)
    }

    private fun validatedBusinessType(
        claim: NaraSourcePayloadJobClaimResult,
        sourcePayload: BidNoticeListSourcePayloadResult,
    ): BidType {
        val jobBusinessType =
            claim.businessType
                ?: throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문 처리 Job에 업무 유형이 없습니다. jobId=${claim.jobId}",
                )
        val operationName =
            sourcePayload.sourceOperation
                ?: throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문에 source operation이 없습니다. jobId=${claim.jobId}",
                )
        val sourceOperation =
            try {
                NaraSourceOperation.valueOf(operationName)
            } catch (_: IllegalArgumentException) {
                throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문의 source operation이 올바르지 않습니다. jobId=${claim.jobId}, operation=$operationName",
                )
            }
        if (sourceOperation.bidType != jobBusinessType) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 목록 원문 처리 Job과 원문의 업무 유형이 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, jobBusinessType=$jobBusinessType, operation=$operationName",
            )
        }
        return jobBusinessType
    }
}

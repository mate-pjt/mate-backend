package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 면허제한 원문을 준비하고 token 기반 finalizer로 넘긴다. */
@Service
class BidNoticeLicenseLimitSourcePayloadJobHandler(
    private val sourcePayloadPort: BidNoticeLicenseLimitSourcePayloadPort,
    private val preparationService: BidNoticeLicenseLimitSourcePayloadPreparationService,
    private val finalizer: BidNoticeLicenseLimitSourcePayloadJobFinalizer,
    private val clock: Clock,
) : NaraSourcePayloadJobHandler {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.LICENSE_LIMIT

    override fun prepare(claim: NaraSourcePayloadJobClaimResult): BidNoticeLicenseLimitSourcePayloadPreparedResult {
        if (claim.payloadType != NaraSourcePayloadType.LICENSE_LIMIT) {
            permanentError("면허제한 handler가 다른 유형의 Job을 받았습니다. payloadType=${claim.payloadType}")
        }
        val saved =
            sourcePayloadPort.findByProcessingJobId(claim.jobId)
                ?: permanentError("면허제한 Job과 연결된 원문을 찾을 수 없습니다. jobId=${claim.jobId}")
        if (
            saved.processingJobId != claim.jobId ||
            saved.requestKey != claim.requestKey ||
            saved.collectionRunId != claim.collectionRunId ||
            saved.collectionOperation != claim.collectionOperation
        ) {
            permanentError(
                "면허제한 Job과 원문 연결 정보가 일치하지 않습니다. " +
                    "jobId=${claim.jobId}, sourcePayloadId=${saved.id}",
            )
        }
        return preparationService.prepare(saved, OffsetDateTime.now(clock))
    }

    override fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean {
        val licenseLimitResult =
            preparedResult as? BidNoticeLicenseLimitSourcePayloadPreparedResult
                ?: permanentError(
                    "면허제한 handler가 다른 종류의 준비 결과를 받았습니다. payloadType=${preparedResult.payloadType}",
                )
        return finalizer.finalize(claim, licenseLimitResult)
    }

    private fun permanentError(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)
}

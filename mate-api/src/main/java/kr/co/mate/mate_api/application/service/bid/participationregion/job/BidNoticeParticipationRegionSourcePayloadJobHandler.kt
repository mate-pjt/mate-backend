package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 참가가능지역 Job이 가리키는 원문 JSON을 준비하고 token 기반 결과 확정기로 넘기는 handler다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadJobHandler(
    private val sourcePayloadPort: BidNoticeParticipationRegionSourcePayloadPort,
    private val preparationService: BidNoticeParticipationRegionSourcePayloadPreparationService,
    private val finalizer: BidNoticeParticipationRegionSourcePayloadJobFinalizer,
    private val clock: Clock,
) : NaraSourcePayloadJobHandler {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION

    /** 공통 Job과 연결된 참가가능지역 원문을 찾아 긴 transaction 없이 처리 결과를 준비한다. */
    override fun prepare(claim: NaraSourcePayloadJobClaimResult): BidNoticeParticipationRegionSourcePayloadPreparedResult {
        val saved =
            sourcePayloadPort.findByProcessingJobId(claim.jobId)
                ?: throw NaraSourcePayloadJobPermanentException(
                    "참가가능지역 Job과 연결된 원문 JSON 저장 데이터를 찾을 수 없습니다. jobId=${claim.jobId}",
                )

        return preparationService.prepare(saved, OffsetDateTime.now(clock))
    }

    /** 준비 결과의 종류를 확인하고 참가가능지역 전용 결과 확정 transaction을 실행한다. */
    override fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean {
        val participationRegionResult =
            preparedResult as? BidNoticeParticipationRegionSourcePayloadPreparedResult
                ?: throw NaraSourcePayloadJobPermanentException(
                    "참가가능지역 handler가 다른 종류의 준비 결과를 받았습니다. payloadType=${preparedResult.payloadType}",
                )
        return finalizer.finalize(claim, participationRegionResult)
    }
}

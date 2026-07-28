package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** transaction 밖에서 준비한 기초금액 공통 Job 처리 결과다. */
sealed interface BidNoticeBaseAmountSourcePayloadPreparedResult : NaraSourcePayloadJobPreparedResult {
    override val payloadType: NaraSourcePayloadType
        get() = NaraSourcePayloadType.BASE_AMOUNT

    data class Normalize(
        val command: BidNoticeBaseAmountNormalizeCommand,
    ) : BidNoticeBaseAmountSourcePayloadPreparedResult

    data class BatchFailure(
        val itemCount: Int,
        val errorMessage: String,
        val processedAt: OffsetDateTime,
    ) : BidNoticeBaseAmountSourcePayloadPreparedResult
}

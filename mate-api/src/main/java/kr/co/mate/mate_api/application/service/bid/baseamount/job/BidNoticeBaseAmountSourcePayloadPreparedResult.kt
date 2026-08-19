package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** transaction 밖에서 준비한 기초금액 공통 Job 처리 결과다. */
sealed interface BidNoticeBaseAmountSourcePayloadPreparedResult : NaraSourcePayloadJobPreparedResult {
    val businessType: BidType

    override val payloadType: NaraSourcePayloadType
        get() = NaraSourcePayloadType.BASE_AMOUNT

    /** 정규화 command와 이를 만든 원문의 업무 유형을 finalizer에 전달한다. */
    data class Normalize(
        override val businessType: BidType,
        val command: BidNoticeBaseAmountNormalizeCommand,
    ) : BidNoticeBaseAmountSourcePayloadPreparedResult

    /** envelope 실패 시에도 원문과 Job 업무 유형을 finalizer까지 보존한다. */
    data class BatchFailure(
        override val businessType: BidType,
        val itemCount: Int,
        val errorMessage: String,
        val processedAt: OffsetDateTime,
    ) : BidNoticeBaseAmountSourcePayloadPreparedResult
}

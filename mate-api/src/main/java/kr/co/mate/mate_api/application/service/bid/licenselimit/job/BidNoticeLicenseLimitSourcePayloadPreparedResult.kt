package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** transaction 밖에서 준비한 면허제한 처리 결과다. */
sealed interface BidNoticeLicenseLimitSourcePayloadPreparedResult : NaraSourcePayloadJobPreparedResult {
    data class Normalize(
        val command: BidNoticeLicenseLimitNormalizeCommand,
        val requestScope: BidNoticeLicenseLimitRequestScope,
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.LICENSE_LIMIT,
    ) : BidNoticeLicenseLimitSourcePayloadPreparedResult

    data class BatchFailure(
        val itemCount: Int,
        val errorMessage: String,
        val processedAt: OffsetDateTime,
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.LICENSE_LIMIT,
    ) : BidNoticeLicenseLimitSourcePayloadPreparedResult
}

package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportCommand
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultExternalFailureType
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** Pipeline이 비밀값 없이 전달하는 BID_RESULT target 최종 외부 실패다. */
data class BidNoticeResultTargetFailureRequest(
    @field:Positive val collectionRunId: Long,
    @field:NotNull val sourceOperation: BidNoticeResultSourceOperation,
    @field:NotNull val businessType: BidType,
    @field:NotBlank @field:Size(max = 250) val directRequestKey: String,
    @field:Positive val failedPageNo: Int,
    @field:NotNull val errorType: BidNoticeResultExternalFailureType,
    @field:NotBlank @field:Pattern(regexp = "[A-Z0-9_.:-]{1,100}") val errorCode: String,
    val retryable: Boolean,
    @field:NotNull val failedAt: OffsetDateTime,
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
) {
    fun toCommand(targetId: Long) =
        BidNoticeResultTargetFailureReportCommand(
            targetId,
            collectionRunId,
            sourceOperation,
            businessType,
            directRequestKey,
            failedPageNo,
            errorType,
            errorCode,
            retryable,
            failedAt,
            rangeOwnership?.toOwnership(collectionRunId),
        )
}

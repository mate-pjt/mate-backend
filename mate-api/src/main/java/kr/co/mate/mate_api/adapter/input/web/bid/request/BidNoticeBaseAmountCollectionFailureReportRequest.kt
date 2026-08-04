package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime
import java.util.UUID

@Schema(description = "나라장터 기초금액/A 단건 호출 최종 실패 보고")
data class BidNoticeBaseAmountCollectionFailureReportRequest(
    @field:NotBlank
    @field:Size(max = 250)
    val requestKey: String,
    @field:Positive
    val collectionRunId: Long,
    @field:Positive
    val bidNoticeId: Long,
    @field:NotNull
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val nextCheckAt: OffsetDateTime? = null,
    @field:Positive
    val manualCollectionRequestId: Long? = null,
    val manualProcessingToken: UUID? = null,
    @field:NotBlank
    @field:Size(max = 100)
    val errorCode: String,
    @field:NotBlank
    @field:Size(max = 1000)
    val errorMessage: String,
)

fun BidNoticeBaseAmountCollectionFailureReportRequest.toCommand(): BidNoticeBaseAmountCollectionFailureReportCommand =
    BidNoticeBaseAmountCollectionFailureReportCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        bidNoticeId = bidNoticeId,
        targetType = targetType,
        nextCheckAt = nextCheckAt,
        manualCollectionRequestId = manualCollectionRequestId,
        manualProcessingToken = manualProcessingToken,
        errorCode = errorCode,
        errorMessage = errorMessage,
    )

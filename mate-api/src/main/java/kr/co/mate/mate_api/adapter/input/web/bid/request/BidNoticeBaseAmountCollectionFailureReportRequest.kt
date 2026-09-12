package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

/** Airflow가 기초금액 또는 A 단건 호출의 최종 실패를 보고하는 HTTP 요청이다. */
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
    val businessType: BidType? = null,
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
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
)

/** legacy 업무 유형 누락을 공사로 확정하고 application의 non-null command로 변환한다. */
fun BidNoticeBaseAmountCollectionFailureReportRequest.toCommand(): BidNoticeBaseAmountCollectionFailureReportCommand =
    BidNoticeBaseAmountCollectionFailureReportCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        bidNoticeId = bidNoticeId,
        targetType = targetType,
        businessType = businessType ?: BidType.CONSTRUCTION,
        nextCheckAt = nextCheckAt,
        manualCollectionRequestId = manualCollectionRequestId,
        manualProcessingToken = manualProcessingToken,
        errorCode = errorCode,
        errorMessage = errorMessage,
        rangeOwnership = rangeOwnership?.toOwnership(collectionRunId),
    )

package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import tools.jackson.databind.annotation.JsonDeserialize
import java.time.OffsetDateTime
import java.util.UUID

/** Airflow가 전달하는 기초금액 또는 A 전용 원문 접수 요청이다. */
@Schema(description = "나라장터 기초금액/A 원문 비동기 접수 요청")
data class BidNoticeBaseAmountSourcePayloadIngestRequest(
    @field:NotBlank
    @field:Size(max = 250)
    val requestKey: String,
    @field:Positive
    val collectionRunId: Long,
    @field:NotNull
    val collectionOperation: NaraCollectionRunOperation,
    @field:NotNull
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val businessType: BidType? = null,
    @field:NotNull
    val requestScope: BidNoticeBaseAmountRequestScope,
    @field:Positive
    val pageNo: Int? = null,
    @field:Positive
    val targetBidNoticeId: Long? = null,
    @field:Size(max = 20)
    val requestedBidNtceNo: String? = null,
    @field:Size(max = 10)
    val requestedBidNtceOrd: String? = null,
    val nextCheckAt: OffsetDateTime? = null,
    @field:Positive
    val manualCollectionRequestId: Long? = null,
    val manualProcessingToken: UUID? = null,
    @field:NotNull
    @field:JsonObject
    // 저장 원문과 같은 숫자 형식으로 읽어야 재전송 시 저장된 요청 파라미터와 같은 값으로 비교된다.
    @param:JsonDeserialize(using = DecimalPreservingJsonNodeDeserializer::class)
    val requestParams: JsonNode,
    @field:NotNull
    val fetchedAt: OffsetDateTime,
    @field:NotNull
    @field:JsonObject
    @param:JsonDeserialize(using = DecimalPreservingJsonNodeDeserializer::class)
    val payload: JsonNode,
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
)

/** legacy 업무 유형 누락을 공사로 확정하고 application의 non-null command로 변환한다. */
fun BidNoticeBaseAmountSourcePayloadIngestRequest.toCommand(): BidNoticeBaseAmountSourcePayloadIngestCommand =
    BidNoticeBaseAmountSourcePayloadIngestCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        sourceOperation = sourceOperation,
        businessType = businessType ?: BidType.CONSTRUCTION,
        requestScope = requestScope,
        pageNo = pageNo,
        targetBidNoticeId = targetBidNoticeId,
        requestedBidNtceNo = requestedBidNtceNo?.trim()?.takeIf(String::isNotEmpty),
        requestedBidNtceOrd = requestedBidNtceOrd?.trim()?.takeIf(String::isNotEmpty),
        nextCheckAt = nextCheckAt,
        manualCollectionRequestId = manualCollectionRequestId,
        manualProcessingToken = manualProcessingToken,
        requestParams = requestParams,
        fetchedAt = fetchedAt,
        payloadJson = payload,
        rangeOwnership = rangeOwnership?.toOwnership(collectionRunId),
    )

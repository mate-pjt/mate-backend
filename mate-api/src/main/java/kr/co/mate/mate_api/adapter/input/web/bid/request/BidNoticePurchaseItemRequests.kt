package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.util.UUID

/** Airflow가 전달하는 구매품목 원문 한 페이지의 기존 원문 envelope 확장이다. */
data class BidNoticePurchaseItemSourcePayloadIngestRequest(
    @field:NotBlank @field:Pattern(regexp = "NARA") val source: String,
    @field:NotBlank @field:Size(max = 100) val operation: String,
    @field:NotNull val collectionMode: NaraCollectionMode,
    @field:NotBlank @field:Size(max = 250) val requestKey: String,
    @field:NotNull @field:JsonObject val requestParams: JsonNode,
    @field:NotNull @field:JsonObject val payloadJson: JsonNode,
    @field:NotNull val fetchedAt: OffsetDateTime,
    @field:Positive val collectionRunId: Long,
    @field:NotNull val collectionOperation: NaraCollectionRunOperation,
    @field:Positive val collectionTargetId: Long? = null,
    @field:Positive val targetPageCount: Int? = null,
    @field:Positive val manualCollectionRequestId: Long? = null,
    val manualProcessingToken: UUID? = null,
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
) {
    /** 기존 원문 envelope와 엄격히 파싱한 범위 소유권을 application command로 전달한다. */
    fun toCommand() =
        BidNoticePurchaseItemSourcePayloadIngestCommand(
            source,
            BidNoticePurchaseItemSourceOperation.fromApiOperation(operation)
                ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "지원하지 않는 구매품목 operation입니다. operation=$operation"),
            collectionMode,
            requestKey,
            requestParams,
            payloadJson,
            fetchedAt,
            collectionRunId,
            collectionOperation,
            collectionTargetId,
            targetPageCount,
            manualCollectionRequestId,
            manualProcessingToken,
            rangeOwnership?.toOwnership(collectionRunId),
        )
}

/** 나라장터 단건 호출의 최종 실패를 target에 연결하는 요청이다. */
data class BidNoticePurchaseItemCollectionFailureRequest(
    @field:Positive val collectionRunId: Long,
    @field:Positive val collectionTargetId: Long,
    @field:NotBlank @field:Size(max = 250) val directRequestKey: String,
    @field:NotBlank @field:Size(max = 100) val errorCode: String,
    @field:NotBlank @field:Size(max = 1000) val errorMessage: String,
    @field:NotNull val failedAt: OffsetDateTime,
    @field:Positive val manualCollectionRequestId: Long? = null,
    val manualProcessingToken: UUID? = null,
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
) {
    fun toCommand() =
        BidNoticePurchaseItemCollectionFailureCommand(
            collectionRunId,
            collectionTargetId,
            directRequestKey,
            errorCode,
            errorMessage,
            failedAt,
            manualCollectionRequestId,
            manualProcessingToken,
            rangeOwnership?.toOwnership(collectionRunId),
        )
}

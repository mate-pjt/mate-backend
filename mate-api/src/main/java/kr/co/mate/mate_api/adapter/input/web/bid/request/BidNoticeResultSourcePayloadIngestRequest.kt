package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** Airflow가 전달하는 BID_RESULT raw 원문 한 page다. */
data class BidNoticeResultSourcePayloadIngestRequest(
    @field:NotBlank @field:Pattern(regexp = "NARA") val source: String,
    @field:NotBlank @field:Size(max = 100) val sourceOperation: String,
    @field:NotBlank @field:Size(max = 30) val requestScope: String,
    @field:NotNull val businessType: BidType,
    @field:NotBlank @field:Size(max = 250) val requestKey: String,
    @field:NotNull @field:JsonObject val requestParams: JsonNode,
    @field:NotNull @field:JsonObject val payloadJson: JsonNode,
    @field:NotNull val fetchedAt: OffsetDateTime,
    @field:Positive val collectionRunId: Long,
    @field:NotNull val collectionOperation: NaraCollectionRunOperation,
    @field:Positive val pageNo: Int,
    @field:Positive val targetId: Long? = null,
    @field:Positive val targetPageCount: Int? = null,
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
) {
    /** 기존 원문 envelope와 엄격히 파싱한 범위 소유권을 application command로 전달한다. */
    fun toCommand() =
        BidNoticeResultSourcePayloadIngestCommand(
            source,
            enumValue(sourceOperation, "sourceOperation"),
            enumValue(requestScope, "requestScope"),
            businessType,
            requestKey,
            requestParams,
            payloadJson,
            fetchedAt,
            collectionRunId,
            collectionOperation,
            pageNo,
            targetId,
            targetPageCount,
            rangeOwnership?.toOwnership(collectionRunId),
        )

    private inline fun <reified T : Enum<T>> enumValue(
        value: String,
        label: String,
    ): T =
        try {
            enumValueOf(value)
        } catch (_: IllegalArgumentException) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "지원하지 않는 BID_RESULT $label 값입니다. value=$value")
        }
}

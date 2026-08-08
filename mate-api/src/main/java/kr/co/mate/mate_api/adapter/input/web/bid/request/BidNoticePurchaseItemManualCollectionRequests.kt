package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureCommand
import kr.co.mate.mate_api.global.security.AdminRequestActor
import java.util.UUID

data class BidNoticePurchaseItemManualCollectionCreateRequest(
    @field:NotBlank @field:Size(max = 250) val idempotencyKey: String,
    @field:Positive val bidNoticeId: Long,
) {
    fun toCommand(actor: AdminRequestActor) =
        BidNoticePurchaseItemManualCollectionCreateCommand(
            idempotencyKey,
            bidNoticeId,
            actor.principal,
            actor.operatorId,
        )
}

/** Airflow DAG conf의 triggerGeneration을 그대로 전달해 과거 generation claim을 fence한다. */
data class BidNoticePurchaseItemManualCollectionClaimRequest(
    @field:Positive val triggerGeneration: Long,
)

data class BidNoticePurchaseItemManualCollectionCompleteRequest(
    @field:NotNull val manualProcessingToken: UUID,
) {
    fun toCommand(requestId: Long) = BidNoticePurchaseItemManualCollectionCompleteCommand(requestId, manualProcessingToken)
}

data class BidNoticePurchaseItemManualCollectionFailureRequest(
    @field:NotNull val manualProcessingToken: UUID,
    @field:NotBlank @field:Pattern(regexp = "[A-Z][A-Z0-9_.-]{0,99}") val errorCode: String,
    @field:NotBlank @field:Size(max = 1000) val errorMessage: String,
) {
    fun toCommand(requestId: Long) =
        BidNoticePurchaseItemManualCollectionFailureCommand(
            requestId,
            manualProcessingToken,
            errorCode,
            errorMessage,
        )
}

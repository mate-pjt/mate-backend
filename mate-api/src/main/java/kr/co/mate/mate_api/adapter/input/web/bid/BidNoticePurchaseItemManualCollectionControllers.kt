package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionClaimRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionCompleteRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemManualCollectionClaimResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemManualCollectionCreateResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemManualCollectionTerminalResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/admin/nara/purchase-item-collection-requests")
class BidNoticePurchaseItemManualCollectionAdminController(
    private val createUseCase: BidNoticePurchaseItemManualCollectionCreateUseCase,
    private val actorResolver: AdminRequestActorResolver,
) {
    @PostMapping
    fun create(
        @Valid @RequestBody request: BidNoticePurchaseItemManualCollectionCreateRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemManualCollectionCreateResponse>> =
        ResponseEntity
            .status(HttpStatus.ACCEPTED)
            .body(CommonResponse.success(createUseCase.create(request.toCommand(actorResolver.resolve(authentication))).toResponse()))
}

@Validated
@RestController
@RequestMapping("/internal/v1/nara/purchase-item-collection-requests")
class BidNoticePurchaseItemManualCollectionInternalController(
    private val claimUseCase: BidNoticePurchaseItemManualCollectionClaimUseCase,
    private val completeUseCase: BidNoticePurchaseItemManualCollectionCompleteUseCase,
    private val failureUseCase: BidNoticePurchaseItemManualCollectionFailureUseCase,
) {
    @PostMapping("/{requestId}/claim")
    fun claim(
        @PathVariable @Positive requestId: Long,
        @Valid @RequestBody request: BidNoticePurchaseItemManualCollectionClaimRequest,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemManualCollectionClaimResponse>> =
        ResponseEntity.ok(CommonResponse.success(claimUseCase.claim(requestId, request.triggerGeneration).toResponse()))

    @PostMapping("/{requestId}/complete")
    fun complete(
        @PathVariable @Positive requestId: Long,
        @Valid @RequestBody request: BidNoticePurchaseItemManualCollectionCompleteRequest,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemManualCollectionTerminalResponse>> =
        ResponseEntity.ok(CommonResponse.success(completeUseCase.complete(request.toCommand(requestId)).toResponse()))

    @PostMapping("/{requestId}/failure")
    fun fail(
        @PathVariable @Positive requestId: Long,
        @Valid @RequestBody request: BidNoticePurchaseItemManualCollectionFailureRequest,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemManualCollectionTerminalResponse>> =
        ResponseEntity.ok(CommonResponse.success(failureUseCase.fail(request.toCommand(requestId)).toResponse()))
}

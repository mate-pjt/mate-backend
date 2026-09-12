package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemCollectionFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeOwnedWriteRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemCollectionFailureResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemSectionResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemSourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemTargetSnapshotResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticePurchaseItemUnresolvedTargetsResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTargetUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Pipeline이 사용하는 구매품목 target, 원문, 실패와 미해결 target 내부 API다. */
@RestController
@RequestMapping("/internal/v1/nara")
class BidNoticePurchaseItemInternalController(
    private val snapshotUseCase: BidNoticePurchaseItemTargetSnapshotUseCase,
    private val ingestionUseCase: BidNoticePurchaseItemSourcePayloadIngestionUseCase,
    private val failureUseCase: BidNoticePurchaseItemCollectionFailureUseCase,
    private val unresolvedUseCase: BidNoticePurchaseItemUnresolvedTargetUseCase,
) {
    @PostMapping("/collection-runs/{collectionRunId}/operations/PURCHASE_ITEM/targets", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun createTargets(
        @PathVariable collectionRunId: Long,
        @RequestBody(required = false) request: NaraRangeOwnedWriteRequest? = null,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemTargetSnapshotResponse>> {
        val result = snapshotUseCase.create(collectionRunId, request?.rangeOwnership?.toOwnership(collectionRunId))
        return ResponseEntity
            .status(if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED)
            .body(CommonResponse.success(result.toResponse()))
    }

    @PostMapping(
        "/bid-notice-purchase-items/source-payloads",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun ingest(
        @Valid @RequestBody request: BidNoticePurchaseItemSourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemSourcePayloadIngestResponse>> {
        val result = ingestionUseCase.ingest(request.toCommand())
        return ResponseEntity
            .status(if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED)
            .body(CommonResponse.success(result.toResponse()))
    }

    @PostMapping(
        "/bid-notice-purchase-items/collection-failures",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun reportFailure(
        @Valid @RequestBody request: BidNoticePurchaseItemCollectionFailureRequest,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemCollectionFailureResponse>> =
        ResponseEntity.ok(CommonResponse.success(failureUseCase.report(request.toCommand()).toResponse()))

    @GetMapping(
        "/collection-runs/{collectionRunId}/operations/PURCHASE_ITEM/unresolved-targets",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun unresolved(
        @PathVariable collectionRunId: Long,
        @RequestParam limit: Int,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemUnresolvedTargetsResponse>> =
        ResponseEntity.ok(CommonResponse.success(unresolvedUseCase.find(collectionRunId, limit).toResponse()))
}

/** 사용자에게 기본 상세와 분리된 구매품목 section을 제공한다. */
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticePurchaseItemQueryController(
    private val useCase: BidNoticePurchaseItemQueryUseCase,
) {
    /**
     * 물품·용역 공고의 구매품목 section을 조회한다.
     * [bidClsfcNo]를 생략하면 전체 분류를, 지정하면 공고 소유권이 확인된 해당 분류만 조회하며 공사는 기존 미지원 오류를 유지한다.
     */
    @GetMapping("/{bidNoticeId}/purchase-items", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @PathVariable bidNoticeId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "50") size: Int,
        @RequestParam(required = false) bidClsfcNo: String? = null,
    ): ResponseEntity<CommonResponse<BidNoticePurchaseItemSectionResponse>> {
        if (bidNoticeId <= 0 || page < 0 || size !in 1..100 || page.toLong() * size > Int.MAX_VALUE) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "구매품목 조회 page, size 또는 공고 ID가 올바르지 않습니다.")
        }
        return ResponseEntity.ok(
            CommonResponse.success(
                useCase.get(BidNoticePurchaseItemQuery(bidNoticeId, page, size, bidClsfcNo)).toResponse(),
            ),
        )
    }
}

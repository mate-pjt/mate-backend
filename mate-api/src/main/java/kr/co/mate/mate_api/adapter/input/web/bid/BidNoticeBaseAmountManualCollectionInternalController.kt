package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountManualCollectionClaimResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountManualCollectionPendingResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Airflow가 수동 요청 안전망을 조회하고 단일 처리권을 획득하는 internal API다. */
@Validated
@Tag(name = "기초금액 수동 수집 내부 API")
@RestController
@RequestMapping("/internal/v1/nara/base-amount-collection-requests")
class BidNoticeBaseAmountManualCollectionInternalController(
    private val pendingUseCase: BidNoticeBaseAmountManualCollectionPendingUseCase,
    private val claimUseCase: BidNoticeBaseAmountManualCollectionClaimUseCase,
) {
    @Operation(summary = "PENDING 수동 수집 요청 조회")
    @GetMapping("/pending")
    fun findPending(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountManualCollectionPendingResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                pendingUseCase.findPending(BidNoticeBaseAmountManualCollectionPendingQuery(limit)).toResponse(),
            ),
        )

    @Operation(summary = "수동 수집 처리권 획득")
    @PostMapping("/{requestId}/claim")
    fun claim(
        @PathVariable @Positive requestId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountManualCollectionClaimResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                claimUseCase.claim(BidNoticeBaseAmountManualCollectionClaimCommand(requestId)).toResponse(),
            ),
        )
}

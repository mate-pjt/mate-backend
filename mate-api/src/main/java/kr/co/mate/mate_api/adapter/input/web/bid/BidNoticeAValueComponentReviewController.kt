package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeAValueComponentApproveRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeAValueComponentReprocessResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeAValueComponentReviewResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentRejectCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** A 구성항목 정의 검토와 재처리를 운영자가 제어하는 internal API다. */
@Tag(name = "A 구성항목 정의 검토 내부 API")
@RestController
@RequestMapping("/internal/v1/nara/a-value-component-definitions")
class BidNoticeAValueComponentReviewController(
    private val reviewUseCase: BidNoticeAValueComponentReviewUseCase,
    private val reprocessUseCase: BidNoticeAValueComponentReprocessUseCase,
) {
    @Operation(summary = "A 구성항목 검토 대상 조회")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getReviewTargets(
        @RequestParam reviewStatus: BidNoticeAValueComponentReviewStatus,
        @RequestParam(defaultValue = "100") limit: Int,
    ): ResponseEntity<CommonResponse<List<BidNoticeAValueComponentReviewResponse>>> {
        if (reviewStatus != BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "현재는 NEEDS_REVIEW 상태 조회만 지원합니다.")
        }
        return ResponseEntity.ok(CommonResponse.success(reviewUseCase.getReviewTargets(limit).map { it.toResponse() }))
    }

    @Operation(summary = "A 구성항목 정의 승인")
    @PostMapping(path = ["/{definitionId}/approval"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun approve(
        @PathVariable definitionId: Long,
        @Valid @RequestBody request: BidNoticeAValueComponentApproveRequest,
    ): ResponseEntity<CommonResponse<BidNoticeAValueComponentReviewResponse>> =
        ResponseEntity.ok(CommonResponse.success(reviewUseCase.approve(request.toCommand(definitionId)).toResponse()))

    @Operation(summary = "A 구성항목 정의 거절")
    @PostMapping(path = ["/{definitionId}/rejection"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun reject(
        @PathVariable definitionId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeAValueComponentReviewResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                reviewUseCase.reject(BidNoticeAValueComponentRejectCommand(definitionId)).toResponse(),
            ),
        )

    @Operation(summary = "실패한 A 구성항목 재처리 요청 수동 재시작")
    @PostMapping(path = ["/reprocess-requests/{requestId}/retry"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun retry(
        @PathVariable requestId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeAValueComponentReprocessResponse>> =
        ResponseEntity.ok(CommonResponse.success(reprocessUseCase.retry(requestId).toResponse()))
}

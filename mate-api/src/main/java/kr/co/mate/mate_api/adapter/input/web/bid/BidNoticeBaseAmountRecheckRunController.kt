package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountRecheckRunCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountRecheckRunCreateResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Airflow가 자동 재확인 대상과 Collection Run을 원자적으로 확정하는 internal API다. */
@Tag(name = "기초금액 자동 재확인 Run 내부 API")
@RestController
@RequestMapping("/internal/v1/nara/base-amount-recheck-runs")
class BidNoticeBaseAmountRecheckRunController(
    private val useCase: BidNoticeBaseAmountRecheckRunCreateUseCase,
) {
    @Operation(summary = "기초금액 자동 재확인 Run 생성")
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @Valid @RequestBody request: BidNoticeBaseAmountRecheckRunCreateRequest,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountRecheckRunCreateResponse>> {
        val result = useCase.create(request.toCommand())
        val status = if (result.collectionRunId != null && !result.duplicate) HttpStatus.CREATED else HttpStatus.OK
        return ResponseEntity.status(status).body(CommonResponse.success(result.toResponse()))
    }
}

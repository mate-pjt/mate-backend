package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeResultTargetFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultTargetFailureResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** BID_RESULT direct target의 최종 나라장터 호출 실패를 접수하는 HTTP 경계다. */
@RestController
@RequestMapping("/internal/v1/nara/bid-result-targets/{targetId}/failures")
class BidNoticeResultTargetFailureController(
    private val useCase: BidNoticeResultTargetFailureReportUseCase,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun report(
        @PathVariable targetId: Long,
        @Valid @RequestBody request: BidNoticeResultTargetFailureRequest,
    ): ResponseEntity<CommonResponse<BidNoticeResultTargetFailureResponse>> {
        val result = useCase.report(request.toCommand(targetId))
        return ResponseEntity
            .status(if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED)
            .body(CommonResponse.success(result.toResponse()))
    }
}

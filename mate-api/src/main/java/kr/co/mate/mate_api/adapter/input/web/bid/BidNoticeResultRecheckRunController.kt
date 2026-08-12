package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeResultRecheckRunCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultRecheckRunCreateResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Pipeline이 due 낙찰결과 재확인 Run과 immutable target snapshot을 생성하는 경계다. */
@RestController
@RequestMapping("/internal/v1/nara/bid-result-recheck-runs")
class BidNoticeResultRecheckRunController(
    private val useCase: BidNoticeResultRecheckRunCreateUseCase,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @Valid @RequestBody request: BidNoticeResultRecheckRunCreateRequest,
    ): ResponseEntity<CommonResponse<BidNoticeResultRecheckRunCreateResponse>> {
        val result = useCase.create(request.toCommand())
        return ResponseEntity
            .status(if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED)
            .body(CommonResponse.success(result.toResponse()))
    }
}

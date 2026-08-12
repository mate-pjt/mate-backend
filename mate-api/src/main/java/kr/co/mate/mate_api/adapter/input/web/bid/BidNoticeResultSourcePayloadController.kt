package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeResultSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultSourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Pipeline이 수집한 BID_RESULT raw 원문을 멱등 접수한다. */
@RestController
@RequestMapping("/internal/v1/nara")
class BidNoticeResultSourcePayloadController(
    private val useCase: BidNoticeResultSourcePayloadIngestionUseCase,
) {
    @PostMapping(
        "/bid-result-source-payloads",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun ingest(
        @Valid @RequestBody request: BidNoticeResultSourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<BidNoticeResultSourcePayloadIngestResponse>> {
        val result = useCase.ingest(request.toCommand())
        return ResponseEntity
            .status(if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED)
            .body(CommonResponse.success(result.toResponse()))
    }
}

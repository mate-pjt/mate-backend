package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeListSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeListSourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@Tag(name = "나라장터 원본 수집 내부 API", description = "Airflow가 호출하는 나라장터 source payload 저장 API")
@RestController
@RequestMapping("/internal/v1/nara/source-payloads")
class BidNoticeListSourcePayloadController(
    private val useCase: BidNoticeListSourcePayloadIngestionUseCase,
) {
    @Operation(
        summary = "나라장터 원본 payload 저장",
        description = "Airflow가 수집한 나라장터 원본 응답 JSON을 requestKey 기준으로 멱등 저장한다.",
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun ingest(
        @Valid @RequestBody request: BidNoticeListSourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<BidNoticeListSourcePayloadIngestResponse>> {
        val result = useCase.ingest(request.toCommand())
        val status = if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED

        return ResponseEntity
            .status(status)
            .body(CommonResponse.success(result.toResponse()))
    }
}

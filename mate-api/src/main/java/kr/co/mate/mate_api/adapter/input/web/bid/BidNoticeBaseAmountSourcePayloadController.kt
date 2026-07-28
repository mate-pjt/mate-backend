package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountSourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Airflow가 나라장터 기초금액과 A 전용 원문을 전달하는 internal API다. */
@Tag(name = "기초금액 원문 수집 내부 API")
@RestController
@RequestMapping("/internal/v1/nara/bid-notice-base-amounts/source-payloads")
class BidNoticeBaseAmountSourcePayloadController(
    private val useCase: BidNoticeBaseAmountSourcePayloadIngestionUseCase,
) {
    @Operation(
        summary = "기초금액/A 원문 접수",
        description = "원문 JSON과 공통 Job의 안전한 저장 결과를 반환하며 정규화 완료를 의미하지 않는다.",
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun ingest(
        @Valid @RequestBody request: BidNoticeBaseAmountSourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountSourcePayloadIngestResponse>> {
        val result = useCase.ingest(request.toCommand())
        val status = if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED
        return ResponseEntity.status(status).body(CommonResponse.success(result.toResponse()))
    }
}

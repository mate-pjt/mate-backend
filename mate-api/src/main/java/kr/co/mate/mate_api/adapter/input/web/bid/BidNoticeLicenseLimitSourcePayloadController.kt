package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeLicenseLimitSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeLicenseLimitSourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Airflow가 수집한 나라장터 공고 면허제한 원문을 backend에 전달할 때 사용하는 internal controller다.
 */
@Tag(name = "공고 면허제한 원문 수집 내부 API", description = "Airflow가 호출하는 공고 면허제한 원문 비동기 접수 API")
@RestController
@RequestMapping("/internal/v1/nara/bid-notice-license-limits/source-payloads")
class BidNoticeLicenseLimitSourcePayloadController(
    private val useCase: BidNoticeLicenseLimitSourcePayloadIngestionUseCase,
) {
    /**
     * 나라장터 공고 면허제한 원문과 공통 처리 Job을 접수한다.
     */
    @Operation(
        summary = "공고 면허제한 원문 ingest",
        description =
            """
            Airflow가 수집한 나라장터 입찰공고정보서비스 면허제한 원문 JSON과 공통 처리 Job을 저장한다.
            HTTP 응답은 정규화 완료가 아니라 안전한 접수 결과를 의미한다.
            source는 NARA, operation은 getBidPblancListInfoLicenseLimit만 허용한다.
            """,
    )
    @PostMapping(
        "/ingest",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun ingest(
        @Valid @RequestBody request: BidNoticeLicenseLimitSourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<BidNoticeLicenseLimitSourcePayloadIngestResponse>> {
        val result = useCase.ingest(request.toCommand())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

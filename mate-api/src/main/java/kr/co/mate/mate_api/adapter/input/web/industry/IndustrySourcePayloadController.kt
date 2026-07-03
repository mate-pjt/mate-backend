package kr.co.mate.mate_api.adapter.input.web.industry

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustrySourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.industry.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustrySourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.toResponse
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Airflow가 수집한 나라장터 업종 마스터 원문을 backend에 전달할 때 사용하는 internal controller다.
 */
@Tag(name = "업종 마스터 원문 수집 내부 API", description = "Airflow가 호출하는 업종 마스터 원문 저장 및 즉시 정규화 API")
@RestController
@RequestMapping("/internal/v1/nara/industry-master/source-payloads")
class IndustrySourcePayloadController(
    private val useCase: IndustrySourcePayloadIngestionUseCase,
) {
    /**
     * 나라장터 업종 마스터 원문을 저장하고 즉시 정규화한다.
     */
    @Operation(
        summary = "업종 마스터 원문 ingest",
        description =
            """
            Airflow가 수집한 나라장터 업종 및 근거법규서비스 원문 JSON을 저장하고 즉시 업종 마스터로 정규화한다.
            source는 NARA, operation은 getIndstrytyBaseLawrgltInfoList만 허용한다.
            """,
    )
    @PostMapping(
        "/ingest",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun ingest(
        @Valid @RequestBody request: IndustrySourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<IndustrySourcePayloadIngestResponse>> {
        val result = useCase.ingest(request.toCommand())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

package kr.co.mate.mate_api.adapter.input.web.industry

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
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
import tools.jackson.databind.JsonNode

/**
 * Airflow가 수집한 나라장터 업종 마스터 원문을 backend에 전달할 때 사용하는 internal controller다.
 */
@Tag(name = "업종 마스터 원문 수집 내부 API", description = "Airflow가 호출하는 업종 원문 및 비동기 처리 Job 접수 API")
@RestController
@RequestMapping("/internal/v1/nara/industry-master/source-payloads")
class IndustrySourcePayloadController(
    private val useCase: IndustrySourcePayloadIngestionUseCase,
) {
    /**
     * 원문 접수 결과를 HTTP 200 공통 envelope로 제공한다.
     * @param request 인증된 수집기가 보낸 원문과 수집 조건
     * @return 새 접수 또는 기존 현재 시도 상태. 접수 성공은 관계 게시 완료를 뜻하지 않는다.
     */
    @Operation(
        summary = "업종 마스터 원문 ingest",
        description =
            """
            Airflow가 수집한 원문 JSON과 공통 처리 Job을 저장한다. 기본 업종 처리는 commit 후 비동기로 진행된다.
            source는 NARA, operation은 getIndstrytyBaseLawrgltInfoList만 허용한다.
            """,
    )
    @PostMapping(
        "/ingest",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun ingest(
        @RequestBody request: JsonNode,
    ): ResponseEntity<CommonResponse<IndustrySourcePayloadIngestResponse>> {
        val result = useCase.ingest(IndustrySourcePayloadIngestRequest.fromJson(request).toCommand())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

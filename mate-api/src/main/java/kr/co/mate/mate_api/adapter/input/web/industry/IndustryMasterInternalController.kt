package kr.co.mate.mate_api.adapter.input.web.industry

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.industry.mapper.toCommands
import kr.co.mate.mate_api.adapter.input.web.industry.mapper.toResponse
import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryMasterBulkUpsertRequest
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryMasterBulkUpsertResponse
import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Airflow가 수집한 나라장터 업종 마스터를 backend에 전달할 때 사용하는 internal controller다.
 *
 * 이 controller는 HTTP 계약만 담당하고, 업종 코드 기준 upsert와 Mate 대분류 검증은
 * 기존 `IndustryMasterUseCase` 흐름에 위임한다.
 */
@Tag(name = "업종 마스터 내부 API", description = "Airflow가 호출하는 업종 마스터 bulk 저장 API")
@RestController
@RequestMapping("/internal/v1/industries")
class IndustryMasterInternalController(
    private val useCase: IndustryMasterUseCase,
) {
    /**
     * 나라장터 업종 마스터 목록을 bulk로 저장하거나 갱신한다.
     */
    @Operation(
        summary = "업종 마스터 bulk 저장",
        description =
            """
            Airflow가 수집한 나라장터 업종 및 근거법규서비스 데이터를 업종 코드 기준으로 저장하거나 갱신한다.
            requestKey는 batch 추적용이며, source는 NARA, operation은 getIndstrytyBaseLawrgltInfoList만 허용한다.
            item의 categoryCodes가 비어 있으면 Mate 기본 대분류인 ETC로 보정한다.
            """,
    )
    @PostMapping(
        "/bulk-upsert",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun bulkUpsert(
        @Valid @RequestBody request: IndustryMasterBulkUpsertRequest,
    ): ResponseEntity<CommonResponse<IndustryMasterBulkUpsertResponse>> {
        val result = useCase.upsertAll(request.toCommands())

        return ResponseEntity
            .ok(CommonResponse.success(result.toResponse(request)))
    }
}

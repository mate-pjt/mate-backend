package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryMasterSyncCompletionRequest
import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryMasterSyncRunRequest
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryMasterSyncRunRegistrationResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryMasterSyncRunResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.toResponse
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionUseCase
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode

/** 기존 내부 token 경계에서 FULL 회차 등록과 조회를 HTTP 200 공통 envelope로 제공한다. */
@RestController
@RequestMapping("/internal/v1/nara/industry-master/sync-runs")
class IndustryMasterSyncRunController(
    private val runs: IndustryMasterSyncRunUseCase,
    private val completion: IndustryMasterSyncCompletionUseCase,
) {
    /**
     * 등록 body를 엄격히 해석해 회차 등록에 전달한다.
     * @param body producer key와 고정 FULL 조건만 포함한 객체
     * @return nullable baseline을 생략하지 않는 등록 응답
     */
    @PostMapping
    fun register(
        @RequestBody body: JsonNode,
    ): CommonResponse<IndustryMasterSyncRunRegistrationResponse> {
        val result = runs.register(IndustryMasterSyncRunRequest.fromJson(body).toCommand())
        return CommonResponse.success(
            IndustryMasterSyncRunRegistrationResponse(result.syncRunId, result.producerRunKey, result.previousAppliedRunId),
        )
    }

    /**
     * 현재 회차 상태를 GET으로 노출한다.
     * @param syncRunId 경로의 회차 ID
     * @return 모든 nullable 집계 키를 포함한 HTTP 200 응답
     */
    @GetMapping("/{syncRunId}")
    fun get(
        @PathVariable syncRunId: Long,
    ): CommonResponse<IndustryMasterSyncRunResponse> = CommonResponse.success(runs.get(syncRunId).toResponse())

    /**
     * 완료 요청을 검증하고 GET과 같은 모든 필드를 HTTP 200 공통 envelope로 직렬화한다.
     * @param syncRunId 대상 회차의 경로 ID
     * @param body expectedRunRevision 하나만 포함한 객체
     * @return INCOMPLETE/BLOCKED/APPLIED/PARTIALLY_APPLIED 상태 응답. 검산 결과의 전달은 HTTP 200이다.
     */
    @PostMapping("/{syncRunId}/completion")
    fun complete(
        @PathVariable syncRunId: Long,
        @RequestBody body: JsonNode,
    ): CommonResponse<IndustryMasterSyncRunResponse> {
        val request = IndustryMasterSyncCompletionRequest.fromJson(body)
        return CommonResponse.success(
            completion.complete(IndustryMasterSyncCompletionCommand(syncRunId, request.expectedRunRevision)).toResponse(),
        )
    }
}

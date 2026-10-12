package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustrySourcePayloadReprocessRequest
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryProcessingFailureResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustrySourcePayloadFailuresResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustrySourcePayloadProcessingResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustrySourcePayloadReprocessResponse
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadProcessingQueryUseCase
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessingUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode

/** 기존 ROLE_INTERNAL_API 경계 아래 상태 조회와 명시 복구를 CommonResponse로 노출한다. */
@RestController
@RequestMapping("/internal/v1/nara/industry-master/source-payloads")
class IndustrySourcePayloadProcessingController(
    private val query: IndustrySourcePayloadProcessingQueryUseCase,
    private val recovery: IndustrySourcePayloadReprocessingUseCase,
) {
    /**
     * 원문을 노출하지 않는 현재 처리 결과를 HTTP 200으로 제공한다.
     * @param sourcePayloadId 경로의 원문 ID
     * @return nullable 성과 키를 포함한 공통 envelope
     */
    @GetMapping("/{sourcePayloadId}")
    fun get(
        @PathVariable sourcePayloadId: Long,
    ): CommonResponse<IndustrySourcePayloadProcessingResponse> {
        val r = query.get(sourcePayloadId)
        return CommonResponse.success(
            IndustrySourcePayloadProcessingResponse(
                r.sourcePayloadId,
                r.processingJobId,
                r.status,
                r.itemCount,
                r.succeededItemCount,
                r.failedItemCount,
                r.resultCountsKnown,
                r.savedMasterItemCount,
                r.deferredRelationItemCount,
                r.insertedMasterCount,
                r.updatedMasterCount,
                r.skippedDeletedMasterCount,
                r.skippedStaleMasterCount,
                r.relationPublicationStatus,
            ),
        )
    }

    /**
     * 정확한 body 형식을 확인하고 명시 복구 use case에 전달한다.
     * @param sourcePayloadId 경로의 원문 ID
     * @param body reprocessKey와 expectedProcessingJobId만 가진 JSON
     * @return 새/기존 복구 시도를 HTTP 200 공통 envelope로 반환한다.
     */
    @PostMapping("/{sourcePayloadId}/processing-attempts")
    fun reprocess(
        @PathVariable sourcePayloadId: Long,
        @RequestBody body: JsonNode,
    ): CommonResponse<IndustrySourcePayloadReprocessResponse> {
        val request = IndustrySourcePayloadReprocessRequest.fromJson(body)
        val r =
            recovery.reprocess(
                IndustrySourcePayloadReprocessCommand(sourcePayloadId, request.reprocessKey, request.expectedProcessingJobId),
            )
        return CommonResponse.success(
            IndustrySourcePayloadReprocessResponse(
                r.sourcePayloadId,
                r.processingJobId,
                r.priorProcessingJobId,
                r.reprocessKey,
                r.duplicate,
                r.status,
            ),
        )
    }

    /**
     * 지정 시도의 실패 위치만 제한 조회한다.
     * @param sourcePayloadId 경로의 원문 ID
     * @param processingJobId 경로의 시도 ID
     * @param afterFailureId 이전 페이지의 cursor
     * @param size 최대 200, 기본 50
     * @param validationRevision 생략 가능하며 지정하면 비음수 Long 범위의 10진 정수만 수락한다.
     * @return 위치 목록과 nullable 다음 cursor를 가진 공통 envelope
     * @throws MateException validationRevision의 형식·범위 오류는 I004/HTTP 400으로 노출한다.
     */
    @GetMapping("/{sourcePayloadId}/processing-attempts/{processingJobId}/failures")
    fun failures(
        @PathVariable sourcePayloadId: Long,
        @PathVariable processingJobId: Long,
        @RequestParam(required = false) afterFailureId: Long?,
        @RequestParam(defaultValue = "50") size: Int,
        @RequestParam(required = false) validationRevision: String?,
    ): CommonResponse<IndustrySourcePayloadFailuresResponse> {
        // HTTP 문자열 coercion으로 부호·실수·boolean·overflow를 검산 번호로 받아들이지 않는다.
        val revision =
            validationRevision?.let {
                if (it.isEmpty() || it.any { digit -> digit !in '0'..'9' }) {
                    throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
                }
                it.toLongOrNull() ?: throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
            }
        val r = query.failures(sourcePayloadId, processingJobId, afterFailureId, size, revision)
        return CommonResponse.success(
            IndustrySourcePayloadFailuresResponse(
                r.items.map {
                    IndustryProcessingFailureResponse(it.failureId, it.itemIndex, it.groupIndex, it.scope, it.errorCode, it.errorField)
                },
                r.nextCursor,
            ),
        )
    }
}

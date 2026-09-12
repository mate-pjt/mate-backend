package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeOperationFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeOperationRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCollectionRunOperationCompleteResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCollectionRunOperationFailureResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 기존 internal 인증 아래 원래 owner의 단계 결과만 전달한다. 일반 수집 종료 API의 bound 거절은 유지한다. */
@RestController
@RequestMapping("/internal/v1/nara/range-collection/attempts", produces = [MediaType.APPLICATION_JSON_VALUE])
class NaraRangeOperationController(
    private val useCase: NaraRangeOperationUseCase,
) {
    /**
     * 단계 완료 결과를 기존 완료 응답 계약으로 직렬화한다.
     * @param attemptId 원래 시도 ID다.
     * @param operation 완료할 등록 단계 이름이다.
     * @param request 범위 없는 원래 flat identity다.
     * @return cache하지 않는 200 완료 결과이며 attempt 전체 성공을 선언하지 않는다.
     */
    @PostMapping("/{attemptId}/operations/{operation}/completions", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun complete(
        @PathVariable attemptId: String,
        @PathVariable operation: String,
        @RequestBody request: NaraRangeOperationRequest,
    ): ResponseEntity<CommonResponse<NaraCollectionRunOperationCompleteResponse>> =
        success(useCase.complete(request.toCommand(attemptId, operation)).toResponse())

    /**
     * 단계 실패 결과를 기존 실패 응답 계약으로 직렬화한다.
     * @param attemptId 원래 시도 ID다.
     * @param operation 실패할 등록 단계 이름이다.
     * @param request flat identity와 안전한 오류 요약이다.
     * @return cache하지 않는 200 실패 결과이며 다른 상세 성공까지 실패로 바꾸지 않는다.
     */
    @PostMapping("/{attemptId}/operations/{operation}/failures", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun fail(
        @PathVariable attemptId: String,
        @PathVariable operation: String,
        @RequestBody request: NaraRangeOperationFailureRequest,
    ): ResponseEntity<CommonResponse<NaraCollectionRunOperationFailureResponse>> =
        success(useCase.fail(request.toCommand(attemptId, operation)).toResponse())

    private fun <T> success(value: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(value))
}

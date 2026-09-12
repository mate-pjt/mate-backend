package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeOperationRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeInitialTargetsResponse
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetPhase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 기존 internal 인증과 원래 owner identity로만 초기 snapshot을 만든다. */
@RestController
@RequestMapping("/internal/v1/nara/range-collection/attempts", produces = [MediaType.APPLICATION_JSON_VALUE])
class NaraRangeInitialTargetController(
    private val useCase: NaraRangeInitialTargetUseCase,
) {
    /**
     * 서버가 정한 phase의 초기 대상만 확정한다.
     * @param attemptId 원래 시도다.
     * @param phase BASE_AMOUNT/A_VALUE/BID_RESULT_SUMMARY 중 하나다.
     * @param request 범위나 공고 선택이 없는 원래 flat owner다.
     * @return cache하지 않는 200 snapshot이며 worker 완료를 뜻하지 않는다.
     */
    @PostMapping("/{attemptId}/initial-targets/{phase}", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @PathVariable attemptId: String,
        @PathVariable phase: String,
        @RequestBody request: NaraRangeOperationRequest,
    ): ResponseEntity<CommonResponse<NaraRangeInitialTargetsResponse>> {
        val parsed =
            NaraRangeInitialTargetPhase.entries.firstOrNull { it.name == phase }
                ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        val operation = if (parsed == NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY) "BID_RESULT" else "BASE_AMOUNT"
        val result = useCase.create(NaraRangeInitialTargetCommand(request.toCommand(attemptId, operation), parsed))
        return ResponseEntity
            .ok()
            .cacheControl(
                CacheControl.noStore(),
            ).body(CommonResponse.success(NaraRangeInitialTargetsResponse.from(result)))
    }
}

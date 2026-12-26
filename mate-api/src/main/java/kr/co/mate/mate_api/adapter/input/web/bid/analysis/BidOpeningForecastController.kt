package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidOpeningForecastResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningForecastQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/** AI 투찰가가 끝난 개찰에서 어땠을지를 로그인 없이 볼 수 있게 제공한다. */
@Tag(name = "개찰 분석 API", description = "예비가격 추첨 조합으로 계산한 투찰금액별 유불리 조회 API")
@RestController
class BidOpeningForecastController(
    private val useCase: BidOpeningForecastQueryUseCase,
) {
    /**
     * 개찰 분석 화면에 실제 업체와 나란히 놓을 AI 투찰가의 결과를 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @return 예측이 없던 공고거나, 아직 넣어 보지 않았거나, 이 공고의 회차가 아니면 200과 빈 forecast
     */
    @Operation(summary = "개찰에 AI 투찰가를 넣어 본 결과 조회")
    @GetMapping(
        "/api/v1/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/analysis/forecast",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun getForecastOutcome(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
    ): ResponseEntity<CommonResponse<BidOpeningForecastResponse>> {
        val outcome = useCase.getForecastOutcome(BidOpeningQuery(bidNoticeId, bidResultId))
        return ResponseEntity.ok(CommonResponse.success(BidOpeningForecastResponse(outcome?.toResponse())))
    }
}

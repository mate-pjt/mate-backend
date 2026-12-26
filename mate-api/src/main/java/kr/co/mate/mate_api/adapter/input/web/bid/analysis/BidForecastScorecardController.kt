package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidForecastScorecardResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScorecardQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** AI 투찰가가 얼마나 맞았는지를 로그인 없이 볼 수 있게 공개한다. */
@Tag(name = "개찰 분석 API", description = "예비가격 추첨 조합으로 계산한 투찰금액별 유불리 조회 API")
@RestController
class BidForecastScorecardController(
    private val useCase: BidForecastScorecardQueryUseCase,
) {
    /**
     * AI 성적표 화면을 그린다.
     *
     * @return 아직 AI 투찰가를 넣어 본 개찰이 없으면 data.summary가 null이다.
     */
    @Operation(summary = "AI 투찰가 성적표 조회")
    @GetMapping("/api/v1/bid-notices/forecast-scorecard", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getScorecard(): ResponseEntity<CommonResponse<BidForecastScorecardResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getScorecard().toResponse()))
}

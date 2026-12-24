package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidOpeningSummaryResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 끝난 개찰을 추첨 조합으로 다시 계산한 결과를 로그인 없이 볼 수 있게 제공한다. */
@Tag(name = "개찰 분석 API", description = "예비가격 추첨 조합으로 계산한 투찰금액별 유불리 조회 API")
@RestController
@RequestMapping("/api/v1/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/analysis")
class BidOpeningAnalysisController(
    private val useCase: BidOpeningAnalysisQueryUseCase,
) {
    /**
     * 공고 상세의 개찰 분석 카드를 그릴 요약을 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @return 계산할 수 없는 회차도 200이며, 이유는 data.status로 구분한다.
     */
    @Operation(summary = "개찰 분석 요약 조회")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getSummary(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
    ): ResponseEntity<CommonResponse<BidOpeningSummaryResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getSummary(BidOpeningQuery(bidNoticeId, bidResultId)).toResponse()))
}

package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidNoticeAnalysisResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자의 공고 목록과 알림에 AI 투찰가와 개찰 결과를 덧붙인다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
class BidNoticeAnalysisController(
    private val useCase: BidNoticeAnalysisQueryUseCase,
) {
    /**
     * 화면에 보이는 공고들의 AI 투찰가와 개찰 결과를 한 번에 반환한다.
     *
     * @param principal 로그인한 계정
     * @param ids 쉼표로 나눈 공고 ID. 1개부터 100개까지
     * @return 요청한 순서의 공고. 보여 줄 값이 없는 공고도 빠지지 않는다.
     */
    @Operation(summary = "공고별 AI 투찰가와 개찰 결과 조회")
    @GetMapping("/api/v1/bid-analysis/bid-notices", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getAnalyses(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(required = false) ids: List<Long?>?,
    ): ResponseEntity<CommonResponse<List<BidNoticeAnalysisResponse>>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(useCase.getAnalyses(principal.accountId, ids.orEmpty().map { it ?: 0 }).map { it.toResponse() }))
}

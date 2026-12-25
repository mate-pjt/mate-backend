package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidForecastResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자에게 개찰 전 공고의 AI 투찰가를 보여 준다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
class BidForecastController(
    private val useCase: BidForecastQueryUseCase,
) {
    /**
     * 공고 상세의 AI 투찰가 카드를 그린다.
     *
     * @param principal 로그인한 계정. 회사마다 금액이 조금씩 다르다.
     * @param bidNoticeId 공고 상세의 공고 ID
     * @return 예측할 수 없는 공고도 200이며, 이유는 data.status로 구분한다.
     */
    @Operation(summary = "AI 투찰가 조회")
    @GetMapping("/api/v1/bid-analysis/bid-notices/{bidNoticeId}/forecast", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getForecast(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<BidForecastResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(useCase.getForecast(principal.accountId, bidNoticeId).toResponse()))
}

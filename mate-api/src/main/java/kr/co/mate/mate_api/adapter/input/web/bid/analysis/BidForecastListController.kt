package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidForecastListResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toForecastListResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListSort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자에게 AI 투찰가가 나온 공고를 모아 보여 준다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
class BidForecastListController(
    private val useCase: BidForecastListQueryUseCase,
) {
    /**
     * AI 예측 화면의 공고 목록을 그린다.
     *
     * @param principal 로그인한 계정. 회사마다 금액이 조금씩 다르다.
     * @param bidType 업무. 없으면 모든 업무를 본다.
     * @param keyword 공고명, 기관명, 공고번호의 일부. 없으면 모든 공고에서 찾는다.
     * @param matchedOnly true면 계정의 맞춤 조건에 맞는 공고만
     * @param sort 목록의 순서
     * @param page 0부터 세는 쪽
     * @param size 한 쪽의 공고 수. 1부터 100까지
     * @return 아직 마감하지 않은 공고만 담은 한 쪽
     */
    @Operation(summary = "AI 투찰가가 나온 공고 목록 조회")
    @GetMapping("/api/v1/bid-analysis/forecasts", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getForecasts(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(required = false) bidType: BidType?,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(defaultValue = "false") matchedOnly: Boolean,
        @RequestParam(defaultValue = "CLOSING_SOON") sort: BidForecastListSort,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<BidForecastListResponse>> {
        val query = BidForecastListQuery(bidType, keyword, matchedOnly, sort, page, size)
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(useCase.getForecasts(principal.accountId, query).toForecastListResponse()))
    }
}

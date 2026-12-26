package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidderPerformanceResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderPerformanceQueryUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자에게 한 업체가 여러 개찰에서 거둔 성적을 보여 준다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
@RequestMapping("/api/v1/bid-analysis")
class BidderPerformanceController(
    private val useCase: BidderPerformanceQueryUseCase,
) {
    /**
     * 투찰 성적 화면을 그린다.
     *
     * @param principal 로그인한 계정
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @return 소속 회사가 없으면 data.bidder가, 투찰한 적이 없으면 data.summary가 null이다.
     */
    @Operation(summary = "우리 회사 투찰 성적 조회")
    @GetMapping("/my-company/performance", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getMyCompanyPerformance(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
    ): ResponseEntity<CommonResponse<BidderPerformanceResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(useCase.getMyCompanyPerformance(principal.accountId, period(months, bidType)).toResponse()))

    /**
     * 업체 조회 화면을 그린다.
     *
     * @param bidderId 업체 검색과 순위가 알려 준 업체 ID
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @return 기간 안에 투찰한 적이 없으면 data.summary가 null이다.
     */
    @Operation(summary = "업체 투찰 성적 조회")
    @GetMapping("/bidders/{bidderId}/performance", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidderPerformance(
        @PathVariable bidderId: Int,
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
    ): ResponseEntity<CommonResponse<BidderPerformanceResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getBidderPerformance(bidderId, period(months, bidType)).toResponse()))

    private fun period(
        months: Int,
        bidType: BidType?,
    ) = BidAnalysisPeriodQuery(months, bidType)
}

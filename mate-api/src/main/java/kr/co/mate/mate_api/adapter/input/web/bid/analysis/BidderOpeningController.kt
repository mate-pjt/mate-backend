package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidderOpeningPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toBidderOpeningPageResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderOpeningQueryUseCase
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

/** 로그인한 사용자에게 한 업체가 참여한 개찰을 하나씩 보여 준다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
@RequestMapping("/api/v1/bid-analysis")
class BidderOpeningController(
    private val useCase: BidderOpeningQueryUseCase,
) {
    /**
     * 투찰 성적 화면의 개찰 목록을 반환한다.
     *
     * @param principal 로그인한 계정
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @param firstPlaceOnly true면 1순위였던 개찰만 고른다.
     * @param page 0부터 세는 쪽 번호
     * @param size 한 쪽의 개찰 수(1~100)
     * @return 소속 회사가 없거나 투찰한 적이 없으면 빈 목록
     */
    @Operation(summary = "우리 회사 개찰별 투찰 목록 조회")
    @GetMapping("/my-company/openings", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getMyCompanyOpenings(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
        @RequestParam(defaultValue = "false") firstPlaceOnly: Boolean,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "10") size: Int,
    ): ResponseEntity<CommonResponse<BidderOpeningPageResponse>> {
        val query = BidderOpeningPageQuery(BidAnalysisPeriodQuery(months, bidType), firstPlaceOnly, page, size)
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(useCase.getMyCompanyOpenings(principal.accountId, query).toBidderOpeningPageResponse()))
    }

    /**
     * 업체 조회 화면의 개찰 목록을 반환한다.
     *
     * @param bidderId 업체 검색과 순위가 알려 준 업체 ID
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @param firstPlaceOnly true면 1순위였던 개찰만 고른다.
     * @param page 0부터 세는 쪽 번호
     * @param size 한 쪽의 개찰 수(1~100)
     * @return 마지막 쪽을 넘으면 빈 목록
     */
    @Operation(summary = "업체 개찰별 투찰 목록 조회")
    @GetMapping("/bidders/{bidderId}/openings", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidderOpenings(
        @PathVariable bidderId: Int,
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
        @RequestParam(defaultValue = "false") firstPlaceOnly: Boolean,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "10") size: Int,
    ): ResponseEntity<CommonResponse<BidderOpeningPageResponse>> {
        val query = BidderOpeningPageQuery(BidAnalysisPeriodQuery(months, bidType), firstPlaceOnly, page, size)
        return ResponseEntity.ok(CommonResponse.success(useCase.getBidderOpenings(bidderId, query).toBidderOpeningPageResponse()))
    }
}

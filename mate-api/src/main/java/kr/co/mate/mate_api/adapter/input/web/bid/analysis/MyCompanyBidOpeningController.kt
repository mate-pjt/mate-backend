package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.MyCompanyBidOpeningResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.MyCompanyBidOpeningQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자에게 자기 회사의 개찰 결과를 보여 준다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
@RequestMapping("/api/v1/bid-analysis/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/my-company")
class MyCompanyBidOpeningController(
    private val useCase: MyCompanyBidOpeningQueryUseCase,
) {
    /**
     * 개찰 분석 화면에서 우리 회사 줄을 표시하고, 우리 금액에서 시작해 금액을 바꿔 볼 때 쓴다.
     *
     * @param principal 로그인한 계정
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @return 회사가 없거나 이 개찰에서 가격으로 겨루지 않았으면 200과 빈 company
     */
    @Operation(summary = "우리 회사 개찰 결과 조회")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getMyCompany(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
    ): ResponseEntity<CommonResponse<MyCompanyBidOpeningResponse>> {
        val company = useCase.getMyCompany(principal.accountId, BidOpeningQuery(bidNoticeId, bidResultId))
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(MyCompanyBidOpeningResponse(company?.toResponse())))
    }
}

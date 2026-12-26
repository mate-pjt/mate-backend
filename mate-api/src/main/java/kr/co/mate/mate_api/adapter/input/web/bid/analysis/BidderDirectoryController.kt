package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.request.BidderSearchRequest
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidderRankingResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidderSearchResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderSearchUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자가 볼 업체를 순위나 검색으로 고르게 한다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
@RequestMapping("/api/v1/bid-analysis")
class BidderDirectoryController(
    private val rankings: BidderRankingUseCase,
    private val bidders: BidderSearchUseCase,
) {
    /**
     * 업체 랭킹 화면을 그린다.
     *
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @return 투찰을 충분히 한 업체가 없으면 data.bidders가 비어 있다.
     */
    @Operation(summary = "업체 랭킹 조회")
    @GetMapping("/bidder-rankings", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getRanking(
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
    ): ResponseEntity<CommonResponse<BidderRankingResponse>> =
        ResponseEntity.ok(CommonResponse.success(rankings.getRanking(BidAnalysisPeriodQuery(months, bidType)).toResponse()))

    /**
     * 상호나 사업자번호로 업체를 찾는다. 사업자번호가 주소와 접속 기록에 남지 않도록 본문으로 받는다.
     *
     * @param request 검색어
     * @return 없으면 빈 목록
     */
    @Operation(summary = "업체 검색")
    @PostMapping("/bidder-searches", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun search(
        @RequestBody request: BidderSearchRequest,
    ): ResponseEntity<CommonResponse<List<BidderSearchResponse>>> =
        ResponseEntity.ok(CommonResponse.success(bidders.search(request.keyword).map { it.toResponse() }))
}

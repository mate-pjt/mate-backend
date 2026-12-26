package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.AgencyAnalysisResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.AgencySummaryResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.AgencyAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAnalysisPeriodQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인한 사용자에게 발주기관마다의 예정가격과 참여 업체를 보여 준다. */
@Tag(name = "투찰 분석 API", description = "로그인한 회사 기준의 투찰 결과 조회 API")
@RestController
@RequestMapping("/api/v1/bid-analysis/agencies")
class AgencyAnalysisController(
    private val useCase: AgencyAnalysisQueryUseCase,
) {
    /**
     * 분석할 발주기관을 고르는 화면을 그린다.
     *
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @param keyword 기관명의 일부. 없으면 모든 기관에서 찾는다.
     * @return 개찰이 많은 기관부터 최대 100곳
     */
    @Operation(summary = "분석할 발주기관 조회")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findAgencies(
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
        @RequestParam(required = false) keyword: String?,
    ): ResponseEntity<CommonResponse<List<AgencySummaryResponse>>> {
        val agencies = useCase.findAgencies(BidAnalysisPeriodQuery(months, bidType), keyword)
        return ResponseEntity.ok(CommonResponse.success(agencies.map { it.toResponse() }))
    }

    /**
     * 발주기관 분석 화면을 그린다.
     *
     * @param agencyId 발주기관 목록과 투찰 성적이 알려 준 기관 ID
     * @param months 최근 몇 달을 모을지(3, 6, 12)
     * @param bidType 업무. 없으면 모든 업무를 모은다.
     * @return 기간 안에 분석할 개찰이 없으면 data.summary가 null이다.
     */
    @Operation(summary = "발주기관 분석 조회")
    @GetMapping("/{agencyId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getAgency(
        @PathVariable agencyId: Int,
        @RequestParam(defaultValue = "3") months: Int,
        @RequestParam(required = false) bidType: BidType?,
    ): ResponseEntity<CommonResponse<AgencyAnalysisResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getAgency(agencyId, BidAnalysisPeriodQuery(months, bidType)).toResponse()))
}

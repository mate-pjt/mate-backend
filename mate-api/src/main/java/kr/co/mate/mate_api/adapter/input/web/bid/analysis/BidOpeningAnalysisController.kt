package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidAmountOutcomeResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidOpeningCompanyPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidOpeningLadderPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidOpeningSummaryResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidPlannedPriceResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toCompanyPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toLadderPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidDrawOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanySort
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal

/** 끝난 개찰을 추첨 조합으로 다시 계산한 결과를 로그인 없이 볼 수 있게 제공한다. */
@Tag(name = "개찰 분석 API", description = "예비가격 추첨 조합으로 계산한 투찰금액별 유불리 조회 API")
@RestController
@RequestMapping("/api/v1/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/analysis")
class BidOpeningAnalysisController(
    private val useCase: BidOpeningAnalysisQueryUseCase,
    private val detailUseCase: BidOpeningDetailQueryUseCase,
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

    /**
     * 가격으로 겨룬 업체를 한 쪽씩 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @param sort 개찰 순위 순서(RANK) 또는 1순위 확률이 높은 순서(PROBABILITY)
     * @param page 0부터 세는 쪽 번호
     * @param size 한 쪽의 업체 수(1~100)
     * @return 마지막 쪽을 넘으면 빈 목록
     */
    @Operation(summary = "개찰 분석 업체 목록 조회")
    @GetMapping("/companies", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getCompanies(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
        @RequestParam(defaultValue = "RANK") sort: BidOpeningCompanySort,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<BidOpeningCompanyPageResponse>> {
        val result = detailUseCase.getCompanies(BidOpeningCompanyPageQuery(BidOpeningQuery(bidNoticeId, bidResultId), sort, page, size))
        return ResponseEntity.ok(CommonResponse.success(result.toCompanyPageResponse()))
    }

    /**
     * 사정률 0.1%p 구간의 예정가격 후보와 업체를 낮은 금액부터 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @param fromRate 요약의 rateZones가 알려 준 구간 시작 비율(%)
     * @param page 0부터 세는 쪽 번호
     * @param size 한 쪽의 줄 수(1~100)
     * @return 줄마다 예정가격 후보와 업체 중 하나만 있다.
     */
    @Operation(summary = "개찰 분석 사정률 구간 조회")
    @GetMapping("/ladder", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getLadder(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
        @RequestParam(required = false) fromRate: BigDecimal?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<BidOpeningLadderPageResponse>> {
        val result = detailUseCase.getLadder(BidOpeningLadderPageQuery(BidOpeningQuery(bidNoticeId, bidResultId), fromRate, page, size))
        return ResponseEntity.ok(CommonResponse.success(result.toLadderPageResponse()))
    }

    /**
     * 한 업체가 다른 금액을 냈다면 어땠을지 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @param amount 바꿔 볼 투찰금액(원)
     * @param replacedAmount 이미 참여한 업체라면 실제로 낸 금액. 그 업체 한 곳을 빼고 계산한다.
     * @return 실제 예정가격에서의 자리와 1순위 확률
     */
    @Operation(summary = "투찰금액을 바꿨을 때의 결과 조회")
    @GetMapping("/amount-outcome", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getAmountOutcome(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
        @RequestParam(required = false) amount: BigDecimal?,
        @RequestParam(required = false) replacedAmount: BigDecimal?,
    ): ResponseEntity<CommonResponse<BidAmountOutcomeResponse>> {
        val result =
            detailUseCase.getAmountOutcome(
                BidAmountOutcomeQuery(BidOpeningQuery(bidNoticeId, bidResultId), amount, replacedAmount),
            )
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /**
     * 예비가격 번호 네 개가 뽑혔다면 어땠을지 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @param bidResultId 개찰 결과 조회가 알려 준 회차 ID
     * @param numbers 쉼표로 이은 1부터 15까지의 서로 다른 번호 네 개
     * @return 그 번호의 예정가격, 탈락선, 1순위
     */
    @Operation(summary = "예비가격 번호를 바꿨을 때의 결과 조회")
    @GetMapping("/draw-outcome", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getDrawOutcome(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
        @RequestParam(required = false) numbers: List<Int>?,
    ): ResponseEntity<CommonResponse<BidPlannedPriceResponse>> {
        val result = detailUseCase.getDrawOutcome(BidDrawOutcomeQuery(BidOpeningQuery(bidNoticeId, bidResultId), numbers))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

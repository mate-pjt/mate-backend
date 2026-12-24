package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.BidPriceConditionResponse
import kr.co.mate.mate_api.adapter.input.web.bid.analysis.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/** 투찰가 계산기에 채울 공고의 값을 로그인 없이 볼 수 있게 제공한다. */
@Tag(name = "투찰가 계산 API", description = "투찰금액 계산에 넣을 공고 조건 조회 API")
@RestController
class BidPriceConditionController(
    private val useCase: BidPriceConditionQueryUseCase,
) {
    /**
     * 공고 상세의 투찰가 계산기를 채울 값을 반환한다.
     *
     * @param bidNoticeId 공고 상세의 공고 ID
     * @return 공개되지 않은 값은 null이며 화면에서 직접 넣을 수 있다.
     */
    @Operation(summary = "투찰금액 계산 조건 조회")
    @GetMapping("/api/v1/bid-notices/{bidNoticeId}/bid-price-conditions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getConditions(
        @PathVariable bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<BidPriceConditionResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getConditions(bidNoticeId).toResponse()))
}

package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountSectionResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 공고 상세와 분리된 NOTICE 또는 CLASSIFICATION 기초금액 section을 제공한다. */
@Tag(name = "입찰공고 기초금액 API", description = "공고 또는 입찰분류별 공식 기초금액과 수집 상태 조회 API")
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeBaseAmountSectionQueryController(
    private val useCase: BidNoticeBaseAmountSectionQueryUseCase,
) {
    /**
     * 공사는 NOTICE 기초금액을, 물품·용역은 전체 분류 또는 [bidClsfcNo]로 선택한 분류의 기초금액 section을 조회한다.
     */
    @Operation(summary = "입찰공고 기초금액 section 조회")
    @GetMapping("/{bidNoticeId}/base-amounts", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBaseAmounts(
        @PathVariable bidNoticeId: Long,
        @RequestParam(required = false) bidClsfcNo: String?,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountSectionResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                useCase.get(BidNoticeBaseAmountSectionQuery(bidNoticeId, bidClsfcNo)).toResponse(),
            ),
        )
}

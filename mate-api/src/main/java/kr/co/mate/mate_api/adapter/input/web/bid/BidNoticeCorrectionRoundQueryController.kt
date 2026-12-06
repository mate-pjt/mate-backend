package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeCorrectionRoundListResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQuery
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 공고 상세에서 같은 원본 공고번호의 공개 정정 차수 목록을 제공한다. */
@Tag(name = "입찰공고 정정 차수 API", description = "같은 원본 공고번호로 저장된 공개 정정 차수 조회 API")
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeCorrectionRoundQueryController(
    private val useCase: BidNoticeCorrectionRoundQueryUseCase,
) {
    /** 현재 차수를 포함한 공개 차수를 최신 차수부터 반환하고, 공고 없음은 공통 오류 응답의 404로 노출한다. */
    @Operation(
        summary = "입찰공고 정정 차수 목록 조회",
        description = "같은 원본 공고번호로 저장된 공개 차수를 현재 차수를 포함해 최신 차수부터 조회한다.",
    )
    @ApiResponse(responseCode = "404", description = "공고를 찾을 수 없음")
    @GetMapping("/{bidNoticeId}/correction-rounds", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @PathVariable bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeCorrectionRoundListResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.get(BidNoticeCorrectionRoundQuery(bidNoticeId)).toResponse()))
}

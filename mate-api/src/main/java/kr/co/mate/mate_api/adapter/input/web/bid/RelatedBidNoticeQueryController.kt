package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.bid.request.RelatedBidNoticeRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.RelatedBidNoticeResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springdoc.core.annotations.ParameterObject
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 공개 공고 상세에서 같은 업종·품목 최근공고 Slice를 제공한다. */
@Tag(name = "입찰공고 관련 최근공고 API", description = "현재 공고와 업종·품목 식별값이 같은 활성 최근공고 조회 API")
@Validated
@RestController
@RequestMapping("/api/v1/bid-notices")
class RelatedBidNoticeQueryController(
    private val useCase: RelatedBidNoticeQueryUseCase,
) {
    /** 현재 공고 또는 선택한 분류의 exact-match 최근공고를 count 없는 Slice로 반환한다. */
    @Operation(
        summary = "같은 업종·품목 최근공고 조회",
        description = "저장된 최종 업종·구매품목 식별값으로 아직 참여 가능한 최근공고만 조회한다.",
    )
    @ApiResponse(responseCode = "404", description = "공고를 찾을 수 없음")
    @GetMapping("/{bidNoticeId}/related-notices", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @PathVariable @Positive bidNoticeId: Long,
        @Valid @ParameterObject @ModelAttribute request: RelatedBidNoticeRequest,
    ): ResponseEntity<CommonResponse<RelatedBidNoticeResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.get(request.toQuery(bidNoticeId)).toResponse()))
}

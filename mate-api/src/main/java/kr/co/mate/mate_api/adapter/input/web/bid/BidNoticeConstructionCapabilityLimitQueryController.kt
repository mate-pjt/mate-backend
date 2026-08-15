package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeConstructionCapabilityLimitResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQuery
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 공개 공고 상세에 시공능력평가금액 제한 section을 제공한다. */
@Tag(name = "입찰공고 시공능력 제한 API", description = "공고 원문에 포함된 시공능력평가금액 제한 조회 API")
@Validated
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeConstructionCapabilityLimitQueryController(
    private val useCase: BidNoticeConstructionCapabilityLimitQueryUseCase,
) {
    /** 활성 공고의 current 제한을 원문 그룹·순번 순으로 반환한다. */
    @Operation(
        summary = "입찰공고 시공능력평가금액 제한 조회",
        description = "별도 외부 호출 없이 저장된 공고 원문의 current 제한만 반환한다.",
    )
    @ApiResponse(responseCode = "404", description = "활성 공고를 찾을 수 없음")
    @GetMapping("/{bidNoticeId}/construction-capability-limits", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @PathVariable @Positive bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeConstructionCapabilityLimitResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.get(BidNoticeConstructionCapabilityLimitQuery(bidNoticeId)).toResponse()))
}

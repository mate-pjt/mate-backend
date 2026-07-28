package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountCollectionTargetRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountCollectionTargetResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Airflow가 나라장터 기초금액/A 단건 API를 호출할 대상을 조회하는 internal API다. */
@Tag(name = "기초금액 재확인 대상 내부 API")
@RestController
@RequestMapping("/internal/v1/nara/bid-notices/base-amount-collection-targets")
class BidNoticeBaseAmountCollectionTargetController(
    private val useCase: BidNoticeBaseAmountCollectionTargetUseCase,
) {
    @Operation(
        summary = "기초금액/A 단건 재확인 대상 조회",
        description = "서울 달력 기준 재확인 기한과 다음 확인 시각이 도래한 활성 공고를 반환한다.",
    )
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getTargets(
        @Valid @ModelAttribute request: BidNoticeBaseAmountCollectionTargetRequest,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountCollectionTargetResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getTargets(request.toQuery()).toResponse()))
}

package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountCollectionFailureReportRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountCollectionFailureReportResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Airflow가 나라장터 단건 호출 재시도를 소진한 최종 실패를 보고하는 internal API다. */
@Tag(name = "기초금액 수집 실패 내부 API")
@RestController
@RequestMapping("/internal/v1/nara/bid-notices/base-amount-collection-failures")
class BidNoticeBaseAmountCollectionFailureController(
    private val useCase: BidNoticeBaseAmountCollectionFailureReportUseCase,
) {
    @Operation(
        summary = "기초금액/A 단건 호출 최종 실패 보고",
        description = "같은 requestKey는 멱등 처리하며 대상별 자동 재시도와 검토 필요 상태를 반환한다.",
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun report(
        @Valid @RequestBody request: BidNoticeBaseAmountCollectionFailureReportRequest,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountCollectionFailureReportResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.report(request.toCommand()).toResponse()))
}

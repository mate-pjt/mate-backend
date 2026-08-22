package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultParticipantPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultSectionResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 공고 상세와 분리된 공개 개찰·낙찰 결과 section을 제공한다. */
@Tag(name = "입찰공고 개찰·낙찰 결과 API", description = "현재 결과 요약과 최신 회차 참여업체 조회 API")
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeResultQueryController(
    private val resultQueryUseCase: BidNoticeResultPublicQueryUseCase,
    private val participantQueryUseCase: BidNoticeResultParticipantQueryUseCase,
) {
    /**
     * [bidClsfcNo]를 생략하면 canonical 분류별 전체 active 회차를, 지정하면 해당 분류의 전체 active 회차를 조회한다.
     */
    @Operation(summary = "입찰공고 개찰·낙찰 결과 조회")
    @GetMapping("/{bidNoticeId}/bid-results", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getBidResults(
        @PathVariable bidNoticeId: Long,
        @RequestParam(required = false) bidClsfcNo: String? = null,
    ): ResponseEntity<CommonResponse<BidNoticeResultSectionResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                resultQueryUseCase.get(BidNoticeResultPublicQuery(bidNoticeId, bidClsfcNo)).toResponse(),
            ),
        )

    /** 요청한 공고가 소유한 정확한 개찰 결과 회차의 참여업체를 page로 반환한다. */
    @Operation(summary = "입찰공고의 지정 개찰 결과 회차 참여업체 조회")
    @GetMapping("/{bidNoticeId}/bid-results/{bidResultId}/participants", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getParticipants(
        @PathVariable bidNoticeId: Long,
        @PathVariable bidResultId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "50") size: Int,
    ): ResponseEntity<CommonResponse<BidNoticeResultParticipantPageResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                participantQueryUseCase
                    .get(BidNoticeResultParticipantQuery(bidNoticeId, bidResultId, page, size))
                    .toResponse(),
            ),
        )
}

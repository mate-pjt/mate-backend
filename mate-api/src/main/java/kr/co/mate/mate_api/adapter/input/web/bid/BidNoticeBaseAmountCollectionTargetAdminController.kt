package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountCollectionTargetAdminPageRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountCollectionTargetAdminDetailResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountCollectionTargetAdminPageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountCollectionTargetResumeResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/admin/nara/base-amount-collection-targets")
class BidNoticeBaseAmountCollectionTargetAdminController(
    private val queryUseCase: BidNoticeBaseAmountCollectionTargetAdminQueryUseCase,
    private val resumeUseCase: BidNoticeBaseAmountCollectionTargetResumeUseCase,
) {
    @GetMapping
    fun findTargets(
        @Valid @ModelAttribute request: BidNoticeBaseAmountCollectionTargetAdminPageRequest,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountCollectionTargetAdminPageResponse>> =
        ResponseEntity.ok(CommonResponse.success(queryUseCase.findTargets(request.toQuery()).toResponse()))

    @GetMapping("/{bidNoticeId}/{targetType}")
    fun findTarget(
        @PathVariable bidNoticeId: Long,
        @PathVariable targetType: BidNoticeBaseAmountCollectionTargetType,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountCollectionTargetAdminDetailResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                queryUseCase
                    .findTarget(BidNoticeBaseAmountCollectionTargetAdminDetailQuery(bidNoticeId, targetType))
                    .toResponse(),
            ),
        )

    @PostMapping("/{bidNoticeId}/{targetType}/resume")
    fun resume(
        @PathVariable bidNoticeId: Long,
        @PathVariable targetType: BidNoticeBaseAmountCollectionTargetType,
    ): ResponseEntity<CommonResponse<BidNoticeBaseAmountCollectionTargetResumeResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                resumeUseCase
                    .resume(BidNoticeBaseAmountCollectionTargetResumeCommand(bidNoticeId, targetType))
                    .toResponse(),
            ),
        )
}

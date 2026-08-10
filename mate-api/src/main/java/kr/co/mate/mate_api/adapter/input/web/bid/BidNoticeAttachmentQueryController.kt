package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeAttachmentListResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 사용자에게 기본 상세와 분리된 일반 첨부파일 section을 제공한다. */
@Tag(name = "입찰공고 첨부파일 API", description = "입찰공고 일반 첨부파일 section 조회 API")
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeAttachmentQueryController(
    private val useCase: BidNoticeAttachmentQueryUseCase,
) {
    /** 기본 공고 상세와 분리된 일반 첨부파일 section을 반환한다. */
    @Operation(summary = "입찰공고 첨부파일 목록 조회")
    @GetMapping("/{bidNoticeId}/attachments", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getAttachments(
        @PathVariable bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<BidNoticeAttachmentListResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.get(BidNoticeAttachmentQuery(bidNoticeId)).toResponse()))
}

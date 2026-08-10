package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentListResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAttachmentPreviewType

/** 공고 상세 화면의 독립 첨부파일 section HTTP 응답이다. */
@Schema(description = "입찰공고 일반 첨부파일 section")
data class BidNoticeAttachmentListResponse(
    @field:Schema(description = "backend 공고 ID", example = "42")
    val bidNoticeId: Long,
    @field:Schema(description = "활성 일반 첨부파일 목록")
    val attachments: List<Item>,
) {
    /** 원천 URL을 숨기고 Backend 첨부파일 ID로 본문 API를 호출할 수 있게 하는 항목이다. */
    data class Item(
        @field:Schema(description = "첨부파일 ID", example = "51")
        val attachmentId: Long,
        @field:Schema(description = "원문 응답의 첨부파일 slot 순서", example = "1")
        val fileOrder: Int,
        @field:Schema(description = "첨부파일명", example = "입찰공고서.pdf")
        val fileName: String,
        @field:Schema(description = "파일명 확장자 기반 미리보기 지원 유형", example = "PDF")
        val previewType: BidNoticeAttachmentPreviewType,
    )
}

/** application 결과를 원천 URL이 없는 HTTP 응답으로 변환한다. */
fun BidNoticeAttachmentListResult.toResponse(): BidNoticeAttachmentListResponse =
    BidNoticeAttachmentListResponse(
        bidNoticeId = bidNoticeId,
        attachments =
            attachments.map { attachment ->
                BidNoticeAttachmentListResponse.Item(
                    attachmentId = attachment.attachmentId,
                    fileOrder = attachment.fileOrder,
                    fileName = attachment.fileName,
                    previewType = attachment.previewType,
                )
            },
    )

package kr.co.mate.mate_api.application.port.input.bid.attachment

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAttachmentPreviewType

/** 사용자에게 공고별 활성 일반 첨부파일 section을 제공한다. */
fun interface BidNoticeAttachmentQueryUseCase {
    /** 활성 공고가 소유한 활성 일반 첨부파일을 source slot 순서로 조회한다. */
    fun get(query: BidNoticeAttachmentQuery): BidNoticeAttachmentListResult
}

/** 첨부파일 section을 조회할 공고 식별자다. */
data class BidNoticeAttachmentQuery(
    val bidNoticeId: Long,
)

/** 사용자에게 노출할 공고별 첨부파일 section 결과다. */
data class BidNoticeAttachmentListResult(
    val bidNoticeId: Long,
    val attachments: List<Item>,
) {
    /** 원천 URL을 제외한 개별 첨부파일 표시 정보다. */
    data class Item(
        val attachmentId: Long,
        val fileOrder: Int,
        val fileName: String,
        val previewType: BidNoticeAttachmentPreviewType,
    )
}

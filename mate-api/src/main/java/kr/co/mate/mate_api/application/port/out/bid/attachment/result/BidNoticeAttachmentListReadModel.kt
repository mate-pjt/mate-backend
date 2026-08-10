package kr.co.mate.mate_api.application.port.out.bid.attachment.result

/** DB에서 조회한 활성 공고의 활성 일반 첨부파일 목록이다. */
data class BidNoticeAttachmentListReadModel(
    val bidNoticeId: Long,
    val attachments: List<Item>,
) {
    /** 원천 URL을 제외하고 사용자 목록으로 변환할 개별 첨부파일 정보다. */
    data class Item(
        val attachmentId: Long,
        val fileOrder: Int,
        val fileName: String,
    )
}

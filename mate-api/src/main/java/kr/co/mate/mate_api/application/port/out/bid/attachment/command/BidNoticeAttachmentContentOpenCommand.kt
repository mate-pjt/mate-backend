package kr.co.mate.mate_api.application.port.out.bid.attachment.command

/** 검증된 첨부파일 원천 stream을 열기 위해 외부 adapter에 전달하는 값이다. */
data class BidNoticeAttachmentContentOpenCommand(
    val bidNoticeId: Long,
    val attachmentId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val sourceUrl: String,
)

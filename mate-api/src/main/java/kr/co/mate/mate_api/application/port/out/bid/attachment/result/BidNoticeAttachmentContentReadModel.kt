package kr.co.mate.mate_api.application.port.out.bid.attachment.result

/** 활성 공고가 소유한 활성 일반 첨부파일의 본문 전송용 메타데이터다. */
data class BidNoticeAttachmentContentReadModel(
    val bidNoticeId: Long,
    val attachmentId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val fileName: String,
    val fileUrl: String,
)

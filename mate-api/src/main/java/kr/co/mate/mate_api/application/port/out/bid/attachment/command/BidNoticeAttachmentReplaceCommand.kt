package kr.co.mate.mate_api.application.port.out.bid.attachment.command

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey

/** 실제 반영된 공고의 일반 첨부파일 목록을 통째로 교체하기 위한 값이다. */
data class BidNoticeAttachmentReplaceCommand(
    val noticeKey: BidNoticeSourceKey,
    val attachments: List<Item>,
) {
    /** 나라장터 공고 목록 응답의 source slot과 파일 메타데이터다. */
    data class Item(
        val fileOrder: Int,
        val fileName: String,
        val fileUrl: String,
    )
}

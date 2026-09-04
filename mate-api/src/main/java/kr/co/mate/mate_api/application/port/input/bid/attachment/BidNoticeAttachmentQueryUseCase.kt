package kr.co.mate.mate_api.application.port.input.bid.attachment

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAttachmentPreviewType
import kr.co.mate.mate_api.global.exception.MateException

/** 사용자에게 공개된 공고의 현재 일반 첨부파일 목록을 제공한다. */
fun interface BidNoticeAttachmentQueryUseCase {
    /**
     * 사용자에게 공개된 공고의 일반 첨부파일을 나라장터 원문에 기록된 순서대로 조회한다.
     *
     * @param query 첨부파일 목록을 조회할 공고 ID
     * @return 원천 URL을 제외한 첨부파일 표시 목록
     * @throws MateException 공고가 없거나 삭제·미공개 상태인 경우
     */
    fun get(query: BidNoticeAttachmentQuery): BidNoticeAttachmentListResult
}

/** 첨부파일 목록을 조회할 공고 ID를 담는다. */
data class BidNoticeAttachmentQuery(
    val bidNoticeId: Long,
)

/** 사용자에게 보여줄 공고별 첨부파일 목록이다. */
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

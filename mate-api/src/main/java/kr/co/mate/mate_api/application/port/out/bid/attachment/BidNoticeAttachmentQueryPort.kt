package kr.co.mate.mate_api.application.port.out.bid.attachment

import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentContentReadModel
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentListReadModel

/** 활성 공고의 활성 일반 첨부파일 목록을 조회한다. */
interface BidNoticeAttachmentQueryPort {
    /** 활성 공고의 활성 첨부파일 목록을 안정된 source slot 순서로 조회한다. */
    fun findByBidNoticeId(bidNoticeId: Long): BidNoticeAttachmentListReadModel?

    /** 활성 공고와 활성 첨부파일의 소유 관계가 일치할 때만 본문 메타데이터를 반환한다. */
    fun findContent(
        bidNoticeId: Long,
        attachmentId: Long,
    ): BidNoticeAttachmentContentReadModel?
}

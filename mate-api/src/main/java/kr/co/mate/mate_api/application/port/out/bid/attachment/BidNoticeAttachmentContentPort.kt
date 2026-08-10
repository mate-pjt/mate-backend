package kr.co.mate.mate_api.application.port.out.bid.attachment

import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent

/** 검증된 나라장터 일반 첨부파일의 원천 응답 stream을 연다. */
fun interface BidNoticeAttachmentContentPort {
    /** 원천 응답 header와 첫 buffer를 확인한 뒤 단일 소유권 resource를 반환한다. */
    fun open(command: BidNoticeAttachmentContentOpenCommand): BidNoticeAttachmentOpenedContent
}

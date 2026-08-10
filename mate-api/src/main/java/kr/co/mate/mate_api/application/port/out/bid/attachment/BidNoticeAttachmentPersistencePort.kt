package kr.co.mate.mate_api.application.port.out.bid.attachment

import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand

/** 실제 반영된 공고의 활성 일반 첨부파일 목록을 통째로 교체한다. */
fun interface BidNoticeAttachmentPersistencePort {
    /** 실제 신규·갱신된 공고만 기존 목록을 soft delete하고 새 목록으로 교체한다. */
    fun replaceAll(commands: List<BidNoticeAttachmentReplaceCommand>)
}

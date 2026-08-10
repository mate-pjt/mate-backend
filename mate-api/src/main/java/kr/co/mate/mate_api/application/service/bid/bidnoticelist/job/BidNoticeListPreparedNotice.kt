package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.bid.BidNoticeSourceVersionConflictException
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.application.service.bid.toUpsertCommand

/** 한 공고 버전의 본문과 일반 첨부파일 목록을 함께 비교하는 준비 결과다. */
data class BidNoticeListPreparedNotice(
    val upsertCommand: BidNoticeUpsertCommand,
    val attachmentReplacement: BidNoticeAttachmentReplaceCommand,
)

fun NaraBidNoticeListParsedItem.toPreparedNotice(): BidNoticeListPreparedNotice {
    val command = toUpsertCommand()
    return BidNoticeListPreparedNotice(
        upsertCommand = command,
        attachmentReplacement =
            BidNoticeAttachmentReplaceCommand(
                noticeKey = command.key,
                attachments =
                    attachments.map { attachment ->
                        BidNoticeAttachmentReplaceCommand.Item(
                            fileOrder = attachment.fileOrder,
                            fileName = attachment.fileName,
                            fileUrl = attachment.fileUrl,
                        )
                    },
            ),
    )
}

/** 같은 페이지의 공고와 첨부 목록을 원본 버전 순으로 함께 정리한다. */
fun List<BidNoticeListPreparedNotice>.consolidatePreparedNotices(): List<BidNoticeListPreparedNotice> =
    groupBy { it.upsertCommand.key }
        .map { (key, sameKeyNotices) ->
            val latestSourceVersion = sameKeyNotices.maxOf { it.upsertCommand.sourceVersionAt }
            val latestNotices =
                sameKeyNotices
                    .filter { it.upsertCommand.sourceVersionAt.isEqual(latestSourceVersion) }
                    .distinct()
            if (latestNotices.size != 1) {
                throw BidNoticeSourceVersionConflictException(
                    "같은 원본 버전의 공고 또는 첨부파일 목록이 서로 다릅니다. " +
                        "bidNtceNo=${key.bidNtceNo}, bidNtceOrd=${key.bidNtceOrd}, " +
                        "sourceVersionAt=$latestSourceVersion",
                )
            }
            latestNotices.single()
        }.sortedWith(compareBy({ it.upsertCommand.bidNtceNo }, { it.upsertCommand.bidNtceOrd }))

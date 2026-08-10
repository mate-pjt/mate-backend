package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentQueryPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentContentReadModel
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentListReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ATTACHMENTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL.row
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.OffsetDateTime

/** 공고 최신성에 결합된 첨부파일 전체 교체와 활성 첨부파일 조회를 jOOQ로 수행한다. */
@Repository
class BidNoticeAttachmentPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
) : BidNoticeAttachmentPersistencePort,
    BidNoticeAttachmentQueryPort {
    /** 공고 행을 안정된 순서로 잠근 뒤 활성 첨부파일 목록을 batch로 교체한다. */
    override fun replaceAll(commands: List<BidNoticeAttachmentReplaceCommand>) {
        if (commands.isEmpty()) return
        validateCommands(commands)

        val sortedCommands = commands.sortedWith(compareBy({ it.noticeKey.bidNtceNo }, { it.noticeKey.bidNtceOrd }))
        val keys = sortedCommands.map { row(it.noticeKey.bidNtceNo, it.noticeKey.bidNtceOrd) }
        val notices =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
                .from(BID_NOTICES)
                .where(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(keys))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .orderBy(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
                .forUpdate()
                .fetch()
        if (notices.size != sortedCommands.size) {
            persistenceError(
                "첨부파일 교체 대상 활성 공고를 모두 찾을 수 없습니다. " +
                    "targetCount=${sortedCommands.size}, foundCount=${notices.size}",
            )
        }

        val noticeIdByKey =
            notices.associate { notice ->
                BidNoticeSourceKey(
                    bidNtceNo = required(notice[BID_NOTICES.BID_NTCE_NO], "첨부파일 대상 공고번호가 없습니다."),
                    bidNtceOrd = required(notice[BID_NOTICES.BID_NTCE_ORD], "첨부파일 대상 공고차수가 없습니다."),
                ) to required(notice[BID_NOTICES.ID], "첨부파일 대상 공고 ID가 없습니다.")
            }
        val noticeIds = noticeIdByKey.values.toList()
        val savedAt = OffsetDateTime.now(clock)
        dsl
            .update(BID_NOTICE_ATTACHMENTS)
            .set(BID_NOTICE_ATTACHMENTS.DELETED_AT, savedAt)
            .set(BID_NOTICE_ATTACHMENTS.UPDATED_AT, savedAt)
            .where(BID_NOTICE_ATTACHMENTS.BID_NOTICE_ID.`in`(noticeIds))
            .and(BID_NOTICE_ATTACHMENTS.DELETED_AT.isNull)
            .execute()

        val insertQueries =
            sortedCommands.flatMap { command ->
                val bidNoticeId = noticeIdByKey[command.noticeKey] ?: persistenceError("첨부파일 대상 공고 ID 매핑이 없습니다.")
                command.attachments.sortedBy { it.fileOrder }.map { attachment ->
                    dsl
                        .insertInto(BID_NOTICE_ATTACHMENTS)
                        .set(BID_NOTICE_ATTACHMENTS.BID_NOTICE_ID, bidNoticeId)
                        .set(BID_NOTICE_ATTACHMENTS.FILE_ORDER, attachment.fileOrder.toShort())
                        .set(BID_NOTICE_ATTACHMENTS.FILE_NAME, attachment.fileName)
                        .set(BID_NOTICE_ATTACHMENTS.FILE_URL, attachment.fileUrl)
                        .set(BID_NOTICE_ATTACHMENTS.CREATED_AT, savedAt)
                        .set(BID_NOTICE_ATTACHMENTS.UPDATED_AT, savedAt)
                }
            }
        if (insertQueries.isEmpty()) return
        val results = dsl.batch(insertQueries).execute()
        if (results.size != insertQueries.size || results.any { it != 1 }) {
            persistenceError("첨부파일 batch 저장 건수가 올바르지 않습니다. results=${results.contentToString()}")
        }
    }

    /** 활성 공고의 활성 첨부파일만 source slot과 ID 순으로 조회한다. */
    override fun findByBidNoticeId(bidNoticeId: Long): BidNoticeAttachmentListReadModel? {
        val exists =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(BID_NOTICES)
                    .where(BID_NOTICES.ID.eq(bidNoticeId))
                    .and(BID_NOTICES.DELETED_AT.isNull),
            )
        if (!exists) return null

        val attachments =
            dsl
                .select(
                    BID_NOTICE_ATTACHMENTS.ID,
                    BID_NOTICE_ATTACHMENTS.FILE_ORDER,
                    BID_NOTICE_ATTACHMENTS.FILE_NAME,
                ).from(BID_NOTICE_ATTACHMENTS)
                .where(BID_NOTICE_ATTACHMENTS.BID_NOTICE_ID.eq(bidNoticeId))
                .and(BID_NOTICE_ATTACHMENTS.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_ATTACHMENTS.FILE_ORDER, BID_NOTICE_ATTACHMENTS.ID)
                .fetch { record ->
                    BidNoticeAttachmentListReadModel.Item(
                        attachmentId = required(record[BID_NOTICE_ATTACHMENTS.ID], "첨부파일 ID가 없습니다."),
                        fileOrder = required(record[BID_NOTICE_ATTACHMENTS.FILE_ORDER], "첨부파일 순서가 없습니다.").toInt(),
                        fileName = required(record[BID_NOTICE_ATTACHMENTS.FILE_NAME], "첨부파일명이 없습니다."),
                    )
                }
        return BidNoticeAttachmentListReadModel(bidNoticeId = bidNoticeId, attachments = attachments)
    }

    /** 공고와 첨부파일이 모두 활성이고 소유 관계가 일치할 때만 원천 메타데이터를 반환한다. */
    override fun findContent(
        bidNoticeId: Long,
        attachmentId: Long,
    ): BidNoticeAttachmentContentReadModel? =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICE_ATTACHMENTS.ID,
                BID_NOTICE_ATTACHMENTS.FILE_NAME,
                BID_NOTICE_ATTACHMENTS.FILE_URL,
            ).from(BID_NOTICE_ATTACHMENTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_ATTACHMENTS.BID_NOTICE_ID))
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_ATTACHMENTS.ID.eq(attachmentId))
            .and(BID_NOTICE_ATTACHMENTS.DELETED_AT.isNull)
            .fetchOne { record ->
                BidNoticeAttachmentContentReadModel(
                    bidNoticeId = required(record[BID_NOTICES.ID], "첨부파일 공고 ID가 없습니다."),
                    attachmentId = required(record[BID_NOTICE_ATTACHMENTS.ID], "첨부파일 ID가 없습니다."),
                    bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "첨부파일 공고번호가 없습니다."),
                    bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "첨부파일 공고차수가 없습니다."),
                    fileName = required(record[BID_NOTICE_ATTACHMENTS.FILE_NAME], "첨부파일명이 없습니다."),
                    fileUrl = required(record[BID_NOTICE_ATTACHMENTS.FILE_URL], "첨부파일 URL이 없습니다."),
                )
            }

    private fun validateCommands(commands: List<BidNoticeAttachmentReplaceCommand>) {
        if (commands.map { it.noticeKey }.distinct().size != commands.size) {
            persistenceError("첨부파일 교체 command에 중복 공고 key가 있습니다.")
        }
        commands.forEach { command ->
            if (command.attachments.size > MAX_ATTACHMENT_COUNT) {
                persistenceError("공고별 첨부파일 저장 대상은 최대 10개입니다. noticeKey=${command.noticeKey}")
            }
            val orders = command.attachments.map { it.fileOrder }
            if (orders.any { it !in 1..MAX_ATTACHMENT_COUNT } || orders.distinct().size != orders.size) {
                persistenceError("첨부파일 순서는 1..10 범위에서 유일해야 합니다. noticeKey=${command.noticeKey}")
            }
            if (command.attachments.any { it.fileName.isBlank() || it.fileName.length > MAX_FILE_NAME_LENGTH || it.fileUrl.isBlank() }) {
                persistenceError("첨부파일명 또는 URL 저장값이 올바르지 않습니다. noticeKey=${command.noticeKey}")
            }
        }
    }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        private const val MAX_ATTACHMENT_COUNT = 10
        private const val MAX_FILE_NAME_LENGTH = 400
    }
}

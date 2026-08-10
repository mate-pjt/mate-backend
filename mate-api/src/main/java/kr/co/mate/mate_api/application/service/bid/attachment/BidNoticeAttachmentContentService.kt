package kr.co.mate.mate_api.application.service.bid.attachment

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentUseCase
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentOpenException
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentQueryPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentContentReadModel
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 첨부파일 메타데이터 조회, 원천 URL 검증과 외부 stream 개방을 조합한다. */
@Service
class BidNoticeAttachmentContentService(
    private val queryPort: BidNoticeAttachmentQueryPort,
    private val contentPort: BidNoticeAttachmentContentPort,
    private val urlPolicy: NaraBidNoticeAttachmentUrlPolicy,
    private val contentPolicy: BidNoticeAttachmentContentPolicy,
    private val admissionController: BidNoticeAttachmentStreamAdmissionController,
) : BidNoticeAttachmentContentUseCase {
    /** 외부 I/O 전에 DB 조회를 끝내고 검증된 원천 stream의 소유권을 결과로 이전한다. */
    override fun open(query: BidNoticeAttachmentContentQuery): BidNoticeAttachmentContentResult {
        validateIds(query)
        val metadata =
            queryPort.findContent(query.bidNoticeId, query.attachmentId)
                ?: throw MateException(BidNoticeAttachmentErrorCode.ATTACHMENT_NOT_FOUND)
        val contentDecision = contentPolicy.resolve(metadata.fileName)
        if (query.disposition == BidNoticeAttachmentContentDisposition.INLINE && contentDecision.inlineMaxBytes == null) {
            throw MateException(BidNoticeAttachmentErrorCode.INLINE_NOT_SUPPORTED)
        }
        val urlError = urlPolicy.validate(metadata.fileUrl, metadata.bidNtceNo, metadata.bidNtceOrd)
        if (urlError != null) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "저장된 첨부파일 URL 계약이 올바르지 않습니다.")
        }

        val streamPermit = admissionController.acquire()
        var openedContent: BidNoticeAttachmentOpenedContent? = null
        var ownershipTransferred = false
        try {
            val opened = openUpstream(metadata)
            openedContent = opened
            validatePreviewLength(query.disposition, contentDecision.inlineMaxBytes, opened.contentLength)
            val result =
                BidNoticeAttachmentContentResult(
                    bidNoticeId = metadata.bidNoticeId,
                    attachmentId = metadata.attachmentId,
                    fileName = metadata.fileName,
                    contentType = contentDecision.contentType,
                    contentLength = opened.contentLength,
                    disposition = query.disposition,
                    content = opened,
                    streamPermit = streamPermit,
                )
            ownershipTransferred = true
            return result
        } finally {
            if (!ownershipTransferred) {
                runCatching { openedContent?.close() }
                streamPermit.close()
            }
        }
    }

    /** 외부 연결이나 DB 조회 전에 application 경계의 식별자를 검증한다. */
    private fun validateIds(query: BidNoticeAttachmentContentQuery) {
        if (query.bidNoticeId <= 0L || query.attachmentId <= 0L) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID와 첨부파일 ID는 양수여야 합니다.")
        }
    }

    /** output adapter의 연결 오류를 사용자 API 오류 계약으로 번역한다. */
    private fun openUpstream(metadata: BidNoticeAttachmentContentReadModel) =
        try {
            contentPort.open(
                BidNoticeAttachmentContentOpenCommand(
                    bidNoticeId = metadata.bidNoticeId,
                    attachmentId = metadata.attachmentId,
                    bidNtceNo = metadata.bidNtceNo,
                    bidNtceOrd = metadata.bidNtceOrd,
                    sourceUrl = metadata.fileUrl,
                ),
            )
        } catch (ex: BidNoticeAttachmentContentOpenException.Timeout) {
            throw MateException(BidNoticeAttachmentErrorCode.UPSTREAM_TIMEOUT)
        } catch (ex: BidNoticeAttachmentContentOpenException.BadGateway) {
            throw MateException(BidNoticeAttachmentErrorCode.UPSTREAM_BAD_GATEWAY)
        }

    /** stream을 연 뒤 inline 검증이 실패하면 호출자가 즉시 resource를 닫을 수 있도록 예외를 발생시킨다. */
    private fun validatePreviewLength(
        disposition: BidNoticeAttachmentContentDisposition,
        inlineMaxBytes: Long?,
        contentLength: Long?,
    ) {
        if (disposition != BidNoticeAttachmentContentDisposition.INLINE) return
        val length = contentLength ?: throw MateException(BidNoticeAttachmentErrorCode.PREVIEW_LENGTH_REQUIRED)
        val maxBytes = inlineMaxBytes ?: throw MateException(BidNoticeAttachmentErrorCode.INLINE_NOT_SUPPORTED)
        if (length > maxBytes) throw MateException(BidNoticeAttachmentErrorCode.PREVIEW_SIZE_EXCEEDED)
    }
}

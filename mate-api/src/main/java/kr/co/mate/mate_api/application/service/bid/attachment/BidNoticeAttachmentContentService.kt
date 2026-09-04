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
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 첨부파일 정보와 나라장터 주소를 확인한 뒤 파일 내용을 열어 사용자에게 전송할 준비를 한다. */
@Service
class BidNoticeAttachmentContentService(
    private val queryPort: BidNoticeAttachmentQueryPort,
    private val contentPort: BidNoticeAttachmentContentPort,
    private val urlPolicy: NaraBidNoticeAttachmentUrlPolicy,
    private val contentPolicy: BidNoticeAttachmentContentPolicy,
    private val admissionController: BidNoticeAttachmentStreamAdmissionController,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidNoticeAttachmentContentUseCase {
    /** 외부 파일 연결 전에 데이터베이스 확인을 끝내고, 검증한 파일을 닫을 책임까지 반환 결과에 넘긴다. */
    override fun open(query: BidNoticeAttachmentContentQuery): BidNoticeAttachmentContentResult {
        validateIds(query)
        // 공고 공개를 첨부파일 존재·형식·주소와 외부 연결보다 먼저 확인해 공개 전 공고가 첨부파일 오류로 드러나지 않게 한다.
        publicationGuard.requirePublished(query.bidNoticeId)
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

    /** 외부 파일 연결이나 데이터베이스 조회 전에 공고와 첨부파일 ID가 양수인지 확인한다. */
    private fun validateIds(query: BidNoticeAttachmentContentQuery) {
        if (query.bidNoticeId <= 0L || query.attachmentId <= 0L) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID와 첨부파일 ID는 양수여야 합니다.")
        }
    }

    /** 나라장터 파일 연결의 시간 초과와 잘못된 응답을 사용자에게 노출할 정해진 오류로 바꾼다. */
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

    /** 브라우저 표시용 파일은 길이를 반드시 확인하고, 허용 크기를 넘으면 열린 파일을 닫을 수 있도록 실패시킨다. */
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

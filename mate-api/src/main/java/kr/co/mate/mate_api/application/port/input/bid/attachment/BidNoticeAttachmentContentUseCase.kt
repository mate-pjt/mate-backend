package kr.co.mate.mate_api.application.port.input.bid.attachment

import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.global.exception.MateException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** 사용자에게 공개된 공고의 첨부파일을 열어 웹 응답으로 전송할 수 있게 한다. */
fun interface BidNoticeAttachmentContentUseCase {
    /**
     * 공고가 사용자에게 공개됐는지 먼저 확인한 뒤 해당 공고의 첨부파일인지와 표시·다운로드 방식을 확인해 파일 내용을 연다.
     *
     * @param query 공고 ID, 첨부파일 ID, 브라우저에 바로 표시할지 다운로드할지에 대한 요청값
     * @return 호출자가 한 번 전송하고 반드시 닫아야 하는 첨부파일 본문
     * @throws MateException 공고가 없거나 삭제·미공개 상태이거나 첨부파일·전송·외부 연결 조건이 올바르지 않은 경우
     */
    fun open(query: BidNoticeAttachmentContentQuery): BidNoticeAttachmentContentResult
}

/** 첨부파일을 열 때 필요한 공고·파일 식별자와 표시 방식을 담는다. */
data class BidNoticeAttachmentContentQuery(
    val bidNoticeId: Long,
    val attachmentId: Long,
    val disposition: BidNoticeAttachmentContentDisposition,
)

/** 첨부파일을 브라우저에서 바로 표시할지 내려받게 할지 구분한다. */
enum class BidNoticeAttachmentContentDisposition {
    INLINE,
    ATTACHMENT,
}

/** 파일 전송이 끝나면 동시에 열 수 있는 파일 수 한 칸을 반환한다. */
internal fun interface BidNoticeAttachmentStreamPermit : AutoCloseable {
    override fun close()
}

/** 웹 응답에 사용할 파일명·형식·길이와 열린 첨부파일 내용을 담는다. */
class BidNoticeAttachmentContentResult internal constructor(
    val bidNoticeId: Long,
    val attachmentId: Long,
    val fileName: String,
    val contentType: String,
    val contentLength: Long?,
    val disposition: BidNoticeAttachmentContentDisposition,
    private val content: BidNoticeAttachmentOpenedContent,
    private val streamPermit: BidNoticeAttachmentStreamPermit,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    /** 열린 첨부파일 내용을 사용자 응답으로 한 번 전송한다. */
    fun transferTo(outputStream: OutputStream): Long = content.transferTo(outputStream)

    /** 전송 전후의 실패 여부와 관계없이 열린 파일을 닫고 동시 처리 권한을 반환한다. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            content.close()
        } finally {
            streamPermit.close()
        }
    }
}

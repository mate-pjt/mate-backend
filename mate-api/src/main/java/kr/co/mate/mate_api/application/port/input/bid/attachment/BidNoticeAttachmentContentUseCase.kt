package kr.co.mate.mate_api.application.port.input.bid.attachment

import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** 사용자 요청에 맞는 활성 첨부파일 원천 stream을 열어 HTTP adapter에 전달한다. */
fun interface BidNoticeAttachmentContentUseCase {
    /** 첨부파일 소유 관계와 전송 정책을 검증하고 단일 소유권을 가진 결과를 반환한다. */
    fun open(query: BidNoticeAttachmentContentQuery): BidNoticeAttachmentContentResult
}

/** 첨부파일 본문을 열기 위해 application service에 전달하는 값이다. */
data class BidNoticeAttachmentContentQuery(
    val bidNoticeId: Long,
    val attachmentId: Long,
    val disposition: BidNoticeAttachmentContentDisposition,
)

/** 첨부파일을 브라우저에 표시할지 다운로드할지 나타내는 application 계약이다. */
enum class BidNoticeAttachmentContentDisposition {
    INLINE,
    ATTACHMENT,
}

/** 열린 나라장터 첨부파일이 점유한 동시 처리 permit을 반환하는 수명 계약이다. */
internal fun interface BidNoticeAttachmentStreamPermit : AutoCloseable {
    override fun close()
}

/** HTTP adapter가 안전한 header와 streaming body를 만들 때 사용하는 첨부파일 본문 결과다. */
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

    /** 열린 원천 stream을 사용자 응답 stream으로 한 번 전송한다. */
    fun transferTo(outputStream: OutputStream): Long = content.transferTo(outputStream)

    /** 전송 시작 전 실패를 포함해 보유한 원천 resource를 닫는다. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            content.close()
        } finally {
            streamPermit.close()
        }
    }
}

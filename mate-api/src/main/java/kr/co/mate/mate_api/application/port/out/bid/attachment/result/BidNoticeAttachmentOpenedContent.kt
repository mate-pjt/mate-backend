package kr.co.mate.mate_api.application.port.out.bid.attachment.result

import java.io.OutputStream

/** 원천 HTTP 응답과 body stream의 단일 수명 소유자다. */
interface BidNoticeAttachmentOpenedContent : AutoCloseable {
    /** 원천 서버가 제공한 유효한 전체 byte 길이이며 header가 없으면 `null`이다. */
    val contentLength: Long?

    /** 원천 body를 사용자 output으로 한 번만 전송하고 실제 byte 수를 반환한다. */
    fun transferTo(outputStream: OutputStream): Long
}

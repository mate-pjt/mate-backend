package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody
import java.nio.charset.StandardCharsets

/**
 * application이 연 첨부파일 resource를 안전한 MVC streaming 응답으로 조립한다.
 *
 * 응답 조립 중 실패하면 즉시 닫고, callback이 시작된 뒤에는 전송 성공·실패와 무관하게 닫는다.
 */
@Component
class BidNoticeAttachmentStreamingResponseFactory {
    /** Backend가 재구성한 header와 정확히 한 번 실행되는 streaming body를 만든다. */
    fun create(content: BidNoticeAttachmentContentResult): ResponseEntity<StreamingResponseBody> {
        try {
            val body =
                StreamingResponseBody { outputStream ->
                    try {
                        content.transferTo(outputStream)
                    } finally {
                        content.close()
                    }
                }
            val response =
                ResponseEntity
                    .ok()
                    .contentType(MediaType.parseMediaType(content.contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(content.disposition, content.fileName))
                    .header("X-Content-Type-Options", "nosniff")
            content.contentLength?.let(response::contentLength)
            return response.body(body)
        } catch (ex: Exception) {
            content.close()
            throw ex
        }
    }

    /** 원천 파일명에서 header 제어문자와 경로 구분자를 제거한 UTF-8 disposition을 구성한다. */
    private fun contentDisposition(
        disposition: BidNoticeAttachmentContentDisposition,
        fileName: String,
    ): String {
        val safeFileName =
            fileName
                .map { character ->
                    if (character.code < 0x20 ||
                        character.code == 0x7f ||
                        character == '/' ||
                        character == '\\'
                    ) {
                        '_'
                    } else {
                        character
                    }
                }.joinToString("")
                .ifBlank { "attachment" }
        val type =
            when (disposition) {
                BidNoticeAttachmentContentDisposition.INLINE -> "inline"
                BidNoticeAttachmentContentDisposition.ATTACHMENT -> "attachment"
            }
        return ContentDisposition
            .builder(type)
            .filename(safeFileName, StandardCharsets.UTF_8)
            .build()
            .toString()
    }
}

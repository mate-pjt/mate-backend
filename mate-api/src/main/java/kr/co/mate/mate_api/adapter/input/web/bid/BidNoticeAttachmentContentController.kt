package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentUseCase
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody

/** 첨부파일 본문 HTTP 입력을 application use case와 streaming 응답으로 변환한다. */
@Tag(name = "입찰공고 첨부파일 API", description = "입찰공고 일반 첨부파일 본문 API")
@RestController
@RequestMapping("/api/v1/bid-notices")
class BidNoticeAttachmentContentController(
    private val useCase: BidNoticeAttachmentContentUseCase,
    private val responseFactory: BidNoticeAttachmentStreamingResponseFactory,
    private val streamingInterceptor: BidNoticeAttachmentStreamingCallableInterceptor,
) {
    /** disposition 문자열을 application enum으로 변환해 활성 첨부파일 본문을 반환한다. */
    @Operation(summary = "입찰공고 첨부파일 본문 조회")
    @GetMapping("/{bidNoticeId}/attachments/{attachmentId}/content")
    fun getContent(
        @PathVariable bidNoticeId: Long,
        @PathVariable attachmentId: Long,
        @RequestParam(required = false) disposition: String?,
        request: HttpServletRequest,
    ): ResponseEntity<StreamingResponseBody> {
        val query = BidNoticeAttachmentContentQuery(bidNoticeId, attachmentId, toDisposition(disposition))
        val content = useCase.open(query)
        try {
            streamingInterceptor.register(request, content)
            return responseFactory.create(content)
        } catch (failure: Throwable) {
            content.close()
            throw failure
        }
    }

    /** HTTP query parameter가 허용된 두 값이 아니면 application 호출 전에 입력 오류로 거부한다. */
    private fun toDisposition(value: String?): BidNoticeAttachmentContentDisposition =
        when (value) {
            null -> BidNoticeAttachmentContentDisposition.ATTACHMENT
            "inline" -> BidNoticeAttachmentContentDisposition.INLINE
            "attachment" -> BidNoticeAttachmentContentDisposition.ATTACHMENT
            else -> throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "첨부파일 disposition이 올바르지 않습니다.",
            )
        }
}

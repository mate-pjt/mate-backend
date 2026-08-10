package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.context.request.RequestAttributes
import org.springframework.web.context.request.async.CallableProcessingInterceptor
import java.util.concurrent.Callable

/** callback 미시작, timeout과 연결 오류까지 MVC async 요청에 등록된 첨부파일 자원을 정리한다. */
@Component
class BidNoticeAttachmentStreamingCallableInterceptor : CallableProcessingInterceptor {
    /** Controller가 연 첨부파일을 현재 MVC 요청의 수명에 등록한다. */
    fun register(
        request: HttpServletRequest,
        content: BidNoticeAttachmentContentResult,
    ) {
        request.setAttribute(RESOURCE_ATTRIBUTE, content)
    }

    /** MVC timeout이 callback보다 먼저 발생하면 원천 연결과 permit을 반환한다. */
    override fun <T : Any> handleTimeout(
        request: NativeWebRequest,
        task: Callable<T>,
    ): Any {
        closeRegisteredContent(request)
        return CallableProcessingInterceptor.RESULT_NONE
    }

    /** 사용자 연결 오류 등 async 오류가 발생하면 원천 연결과 permit을 반환한다. */
    override fun <T : Any> handleError(
        request: NativeWebRequest,
        task: Callable<T>,
        throwable: Throwable,
    ): Any {
        closeRegisteredContent(request)
        return CallableProcessingInterceptor.RESULT_NONE
    }

    /** 정상 완료와 executor shutdown 제출 실패를 포함한 모든 최종 경로에서 자원을 정리한다. */
    override fun <T : Any> afterCompletion(
        request: NativeWebRequest,
        task: Callable<T>,
    ) {
        closeRegisteredContent(request)
    }

    /** 요청에서 자원을 먼저 제거한 뒤 close 실패가 기존 async 결과를 덮지 않도록 경고만 남긴다. */
    private fun closeRegisteredContent(request: NativeWebRequest) {
        val content =
            request.getAttribute(RESOURCE_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)
                as? BidNoticeAttachmentContentResult ?: return
        request.removeAttribute(RESOURCE_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)
        runCatching { content.close() }
            .onFailure { failure ->
                AppLog.warn(
                    log,
                    "BID_NOTICE_ATTACHMENT_ASYNC_RESOURCE_CLOSE_FAILED",
                    "bidNoticeId=${content.bidNoticeId}, attachmentId=${content.attachmentId}",
                    failure,
                )
            }
    }

    private companion object {
        const val RESOURCE_ATTRIBUTE =
            "kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor.content"
        private val log = LoggerFactory.getLogger(BidNoticeAttachmentStreamingCallableInterceptor::class.java)
    }
}

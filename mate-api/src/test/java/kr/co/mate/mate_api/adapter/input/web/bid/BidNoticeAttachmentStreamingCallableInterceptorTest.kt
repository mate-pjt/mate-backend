package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.RequestAttributes
import org.springframework.web.context.request.ServletWebRequest
import org.springframework.web.context.request.async.CallableProcessingInterceptor
import java.io.IOException
import java.util.concurrent.Callable

class BidNoticeAttachmentStreamingCallableInterceptorTest {
    private val interceptor = BidNoticeAttachmentStreamingCallableInterceptor()
    private val task = Callable { Unit }

    @Test
    @DisplayName("MVC timeout은 등록 자원을 제거하고 닫으며 afterCompletion과 중복되지 않는다")
    fun handleTimeout_registeredContent_closesOnceAndRemovesAttribute() {
        val fixture = fixture()

        val result = interceptor.handleTimeout(fixture.webRequest, task)
        interceptor.afterCompletion(fixture.webRequest, task)

        assertThat(result).isSameAs(CallableProcessingInterceptor.RESULT_NONE)
        assertThat(fixture.registeredContent()).isNull()
        verify(fixture.content, times(1)).close()
    }

    @Test
    @DisplayName("MVC async 오류는 등록 자원을 제거하고 닫으며 원래 오류 처리를 계속한다")
    fun handleError_registeredContent_closesOnceAndReturnsResultNone() {
        val fixture = fixture()

        val result = interceptor.handleError(fixture.webRequest, task, IOException("client disconnected"))
        interceptor.afterCompletion(fixture.webRequest, task)

        assertThat(result).isSameAs(CallableProcessingInterceptor.RESULT_NONE)
        assertThat(fixture.registeredContent()).isNull()
        verify(fixture.content, times(1)).close()
    }

    @Test
    @DisplayName("정상 async 완료도 등록 자원을 제거하고 닫는다")
    fun afterCompletion_registeredContent_closesAndRemovesAttribute() {
        val fixture = fixture()

        interceptor.afterCompletion(fixture.webRequest, task)

        assertThat(fixture.registeredContent()).isNull()
        verify(fixture.content).close()
    }

    @Test
    @DisplayName("자원 close 실패는 timeout 결과를 덮지 않고 attribute를 먼저 제거한다")
    fun handleTimeout_contentCloseFailure_preservesAsyncResult() {
        val fixture = fixture()
        doThrow(IOException("close failed")).`when`(fixture.content).close()

        val result = interceptor.handleTimeout(fixture.webRequest, task)
        interceptor.afterCompletion(fixture.webRequest, task)

        assertThat(result).isSameAs(CallableProcessingInterceptor.RESULT_NONE)
        assertThat(fixture.registeredContent()).isNull()
        verify(fixture.content, times(1)).close()
    }

    private fun fixture(): Fixture {
        val request = MockHttpServletRequest()
        val content = mock(BidNoticeAttachmentContentResult::class.java)
        interceptor.register(request, content)
        return Fixture(ServletWebRequest(request), content)
    }

    private data class Fixture(
        val webRequest: ServletWebRequest,
        val content: BidNoticeAttachmentContentResult,
    ) {
        fun registeredContent(): Any? = webRequest.getAttribute(RESOURCE_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)
    }

    private companion object {
        const val RESOURCE_ATTRIBUTE =
            "kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor.content"
    }
}

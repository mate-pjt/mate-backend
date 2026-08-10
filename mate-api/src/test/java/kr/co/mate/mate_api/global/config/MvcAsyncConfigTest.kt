package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer

class MvcAsyncConfigTest {
    @Test
    @DisplayName("MVC async 설정은 Boot executor와 timeout을 덮어쓰지 않고 첨부파일 interceptor만 등록한다")
    fun configureAsyncSupport_registersOnlyAttachmentInterceptor() {
        val interceptor = mock(BidNoticeAttachmentStreamingCallableInterceptor::class.java)
        val configurer = mock(AsyncSupportConfigurer::class.java)

        MvcAsyncConfig(interceptor).configureAsyncSupport(configurer)

        verify(configurer).registerCallableInterceptors(interceptor)
        verifyNoMoreInteractions(configurer)
    }
}

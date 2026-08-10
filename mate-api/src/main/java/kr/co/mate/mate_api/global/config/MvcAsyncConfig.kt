package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/** Boot의 MVC 비동기 실행기는 유지하고 첨부파일 streaming 자원 정리 interceptor를 등록한다. */
class MvcAsyncConfig(
    private val attachmentStreamingInterceptor: BidNoticeAttachmentStreamingCallableInterceptor,
) : WebMvcConfigurer {
    /** 실행기와 timeout을 덮어쓰지 않고 첨부파일 수명 interceptor만 추가한다. */
    override fun configureAsyncSupport(configurer: AsyncSupportConfigurer) {
        configurer.registerCallableInterceptors(attachmentStreamingInterceptor)
    }
}

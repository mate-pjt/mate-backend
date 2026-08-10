package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentUseCase
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.application.service.bid.attachment.BidNoticeAttachmentStreamAdmissionController
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.io.OutputStream
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@Import(TestcontainersConfiguration::class, MvcAsyncProbeConfiguration::class)
@SpringBootTest(properties = ["mate.bid-notice.attachment-content.max-concurrent-streams=1"])
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MvcAsyncBootIntegrationTest {
    @Autowired
    private lateinit var applicationContext: ApplicationContext

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var admissionController: BidNoticeAttachmentStreamAdmissionController

    @MockitoBean
    private lateinit var attachmentContentUseCase: BidNoticeAttachmentContentUseCase

    @Test
    @DisplayName("커스텀 실행기가 있어도 Boot applicationTaskExecutor는 virtual thread로 실행한다")
    fun applicationTaskExecutor_customExecutorsPresent_executesOnVirtualThread() {
        val applicationExecutor = applicationContext.getBean("applicationTaskExecutor", AsyncTaskExecutor::class.java)
        val sourcePayloadExecutor =
            applicationContext.getBean(AsyncConfig.SOURCE_PAYLOAD_TASK_EXECUTOR, AsyncTaskExecutor::class.java)
        val airflowExecutor =
            applicationContext.getBean(AsyncConfig.AIRFLOW_TRIGGER_TASK_EXECUTOR, AsyncTaskExecutor::class.java)
        val virtualThread = AtomicBoolean(false)
        val completed = CountDownLatch(1)

        applicationExecutor.execute {
            virtualThread.set(Thread.currentThread().isVirtual)
            completed.countDown()
        }

        assertThat(applicationExecutor).isNotSameAs(sourcePayloadExecutor).isNotSameAs(airflowExecutor)
        assertThat(completed.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(virtualThread.get()).isTrue()
    }

    @Test
    @WithMockUser
    @DisplayName("MVC async 요청은 virtual thread와 설정된 5분 timeout을 사용한다")
    fun mvcAsyncRequest_usesVirtualThreadAndConfiguredTimeout() {
        val initialResult =
            mockMvc
                .perform(get(PROBE_PATH))
                .andExpect(request().asyncStarted())
                .andReturn()

        val asyncContext = requireNotNull(initialResult.request.asyncContext)
        assertThat(asyncContext.timeout).isEqualTo(Duration.ofMinutes(5).toMillis())

        mockMvc
            .perform(asyncDispatch(initialResult))
            .andExpect(status().isOk)
            .andExpect(content().string("true"))
    }

    @Test
    @WithMockUser
    @DisplayName("첨부파일 전송은 비동기로 시작하고 완료 후 원천 연결과 동시 처리 permit을 반환한다")
    fun attachmentStreaming_asyncCompletion_closesContentAndReleasesPermit() {
        val responseBytes = "attachment-body".toByteArray()
        val transferStarted = CountDownLatch(1)
        val releaseTransfer = CountDownLatch(1)
        val sourceCloseCount = AtomicInteger()
        val openedContent =
            object : BidNoticeAttachmentOpenedContent {
                override val contentLength: Long = responseBytes.size.toLong()

                override fun transferTo(outputStream: OutputStream): Long {
                    transferStarted.countDown()
                    check(releaseTransfer.await(5, TimeUnit.SECONDS)) { "stream transfer was not released" }
                    outputStream.write(responseBytes)
                    return responseBytes.size.toLong()
                }

                override fun close() {
                    sourceCloseCount.incrementAndGet()
                }
            }
        val contentResult =
            BidNoticeAttachmentContentResult(
                bidNoticeId = 1L,
                attachmentId = 2L,
                fileName = "notice.pdf",
                contentType = "application/pdf",
                contentLength = responseBytes.size.toLong(),
                disposition = BidNoticeAttachmentContentDisposition.ATTACHMENT,
                content = openedContent,
                streamPermit = admissionController.acquire(),
            )
        doReturn(contentResult)
            .`when`(attachmentContentUseCase)
            .open(BidNoticeAttachmentContentQuery(1L, 2L, BidNoticeAttachmentContentDisposition.ATTACHMENT))

        try {
            val initialResult =
                mockMvc
                    .perform(get(ATTACHMENT_CONTENT_PATH))
                    .andExpect(request().asyncStarted())
                    .andReturn()

            assertThat(transferStarted.await(5, TimeUnit.SECONDS)).isTrue()
            assertThatThrownBy { admissionController.acquire() }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(BidNoticeAttachmentErrorCode.STREAM_CAPACITY_EXCEEDED)
                }

            releaseTransfer.countDown()
            mockMvc
                .perform(asyncDispatch(initialResult))
                .andExpect(status().isOk)
                .andExpect(content().bytes(responseBytes))

            assertThat(initialResult.request.getAttribute(ATTACHMENT_RESOURCE_ATTRIBUTE)).isNull()
            assertThat(sourceCloseCount).hasValue(1)
            admissionController.acquire().close()
        } finally {
            releaseTransfer.countDown()
            contentResult.close()
        }
    }

    companion object {
        private const val PROBE_PATH = "/test-support/mvc-async-thread"
        private const val ATTACHMENT_CONTENT_PATH = "/api/v1/bid-notices/1/attachments/2/content"
        private const val ATTACHMENT_RESOURCE_ATTRIBUTE =
            "kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor.content"
    }
}

@TestConfiguration(proxyBeanMethods = false)
private class MvcAsyncProbeConfiguration {
    @Bean
    fun mvcAsyncProbeController(): MvcAsyncProbeController = MvcAsyncProbeController()
}

@RestController
private class MvcAsyncProbeController {
    @GetMapping("/test-support/mvc-async-thread")
    fun currentThreadIsVirtual(): Callable<String> = Callable { Thread.currentThread().isVirtual.toString() }
}

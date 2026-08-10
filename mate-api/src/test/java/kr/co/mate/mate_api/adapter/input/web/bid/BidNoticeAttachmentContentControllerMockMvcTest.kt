package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentUseCase
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.ResponseEntity
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody

@WebMvcTest(BidNoticeAttachmentContentController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidNoticeAttachmentContentControllerMockMvcTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeAttachmentContentUseCase

    @MockitoBean
    private lateinit var responseFactory: BidNoticeAttachmentStreamingResponseFactory

    @MockitoBean
    private lateinit var streamingInterceptor: BidNoticeAttachmentStreamingCallableInterceptor

    @Test
    @DisplayName("disposition을 생략하면 실제 MVC 바인딩에서 ATTACHMENT로 변환한다")
    fun getContent_dispositionOmitted_passesAttachment() {
        val expected = query(BidNoticeAttachmentContentDisposition.ATTACHMENT)
        val content = stubSuccess(expected)

        mockMvc
            .perform(get(CONTENT_PATH))
            .andExpect(status().isOk)

        verify(useCase).open(expected)
        assertRegistered(content)
    }

    @Test
    @DisplayName("빈 disposition query parameter는 기본값으로 대체하지 않고 C001로 거부한다")
    fun getContent_dispositionEmpty_returnsInvalidInput() {
        mockMvc
            .perform(get(CONTENT_PATH).param("disposition", ""))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase, responseFactory, streamingInterceptor)
    }

    @ParameterizedTest(name = "disposition={0}")
    @CsvSource(
        "inline, INLINE",
        "attachment, ATTACHMENT",
    )
    @DisplayName("허용된 disposition은 실제 MVC 바인딩 후 같은 application enum으로 전달한다")
    fun getContent_supportedDisposition_passesExactValue(
        raw: String,
        expectedName: String,
    ) {
        val expected = query(BidNoticeAttachmentContentDisposition.valueOf(expectedName))
        val content = stubSuccess(expected)

        mockMvc
            .perform(get(CONTENT_PATH).param("disposition", raw))
            .andExpect(status().isOk)

        verify(useCase).open(expected)
        assertRegistered(content)
    }

    @ParameterizedTest(name = "invalid disposition={0}")
    @ValueSource(strings = ["preview", "INLINE", "Attachment", " inline "])
    @DisplayName("임의 값·대소문자 오류·공백 포함 disposition은 C001로 거부한다")
    fun getContent_invalidDisposition_returnsInvalidInput(value: String) {
        mockMvc
            .perform(get(CONTENT_PATH).param("disposition", value))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase, responseFactory, streamingInterceptor)
    }

    @Test
    @DisplayName("동시 stream 한도 초과는 HTTP 503과 BNA007로 반환한다")
    fun getContent_streamCapacityExceeded_returnsServiceUnavailable() {
        val expected = query(BidNoticeAttachmentContentDisposition.ATTACHMENT)
        doThrow(MateException(BidNoticeAttachmentErrorCode.STREAM_CAPACITY_EXCEEDED))
            .`when`(useCase)
            .open(expected)

        mockMvc
            .perform(get(CONTENT_PATH))
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("BNA007"))

        verifyNoInteractions(responseFactory, streamingInterceptor)
    }

    private fun stubSuccess(expected: BidNoticeAttachmentContentQuery): BidNoticeAttachmentContentResult {
        val content = mock(BidNoticeAttachmentContentResult::class.java)
        val response: ResponseEntity<StreamingResponseBody> = ResponseEntity.ok().build()
        doReturn(content).`when`(useCase).open(expected)
        doReturn(response).`when`(responseFactory).create(content)
        return content
    }

    private fun assertRegistered(content: BidNoticeAttachmentContentResult) {
        val invocations =
            mockingDetails(streamingInterceptor)
                .invocations
                .filter { it.method.name == "register" }
        assertThat(invocations).hasSize(1)
        assertThat(invocations.single().arguments[0]).isInstanceOf(HttpServletRequest::class.java)
        assertThat(invocations.single().arguments[1]).isSameAs(content)
    }

    private fun query(disposition: BidNoticeAttachmentContentDisposition) =
        BidNoticeAttachmentContentQuery(
            bidNoticeId = 1L,
            attachmentId = 2L,
            disposition = disposition,
        )

    private companion object {
        const val CONTENT_PATH = "/api/v1/bid-notices/1/attachments/2/content"
    }
}

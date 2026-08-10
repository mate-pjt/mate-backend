package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentUseCase
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentListResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentStreamPermit
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAttachmentPreviewType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.http.HttpHeaders
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class BidNoticeAttachmentWebAdapterTest {
    @Test
    @DisplayName("목록 controller는 공개 응답에 원천 URL 없이 식별자·순서·이름·유형만 반환한다")
    fun queryController_result_mapsPublicFieldsOnly() {
        val useCase = mock(BidNoticeAttachmentQueryUseCase::class.java)
        val result =
            BidNoticeAttachmentListResult(
                7L,
                listOf(
                    BidNoticeAttachmentListResult.Item(
                        attachmentId = 11L,
                        fileOrder = 5,
                        fileName = "notice.pdf",
                        previewType = BidNoticeAttachmentPreviewType.PDF,
                    ),
                ),
            )
        doReturn(result).`when`(useCase).get(BidNoticeAttachmentQuery(7L))

        val response = BidNoticeAttachmentQueryController(useCase).getAttachments(7L)

        assertThat(response.statusCode.value()).isEqualTo(200)
        val data = requireNotNull(requireNotNull(response.body).data)
        assertThat(data.bidNoticeId).isEqualTo(7L)
        assertThat(data.attachments.single())
            .extracting("attachmentId", "fileOrder", "fileName", "previewType")
            .containsExactly(11L, 5, "notice.pdf", BidNoticeAttachmentPreviewType.PDF)
    }

    @Test
    @DisplayName("본문 controller는 disposition 기본값과 두 허용값을 정확히 변환한다")
    fun contentController_dispositionValues_passExactQuery() {
        val useCase = mock(BidNoticeAttachmentContentUseCase::class.java)
        val factory = mock(BidNoticeAttachmentStreamingResponseFactory::class.java)
        val controller = BidNoticeAttachmentContentController(useCase, factory, BidNoticeAttachmentStreamingCallableInterceptor())
        val request = mock(HttpServletRequest::class.java)
        listOf(
            "attachment" to BidNoticeAttachmentContentDisposition.ATTACHMENT,
            "inline" to BidNoticeAttachmentContentDisposition.INLINE,
        ).forEach { (raw, expected) ->
            val content = content(disposition = expected)
            val response = BidNoticeAttachmentStreamingResponseFactory().create(content)
            doReturn(content).`when`(useCase).open(BidNoticeAttachmentContentQuery(1L, 2L, expected))
            doReturn(response).`when`(factory).create(content)

            controller.getContent(1L, 2L, raw, request)

            verify(useCase).open(BidNoticeAttachmentContentQuery(1L, 2L, expected))
        }
    }

    @Test
    @DisplayName("대소문자·blank·임의 disposition은 use case 호출 전에 C001로 거부한다")
    fun contentController_invalidDisposition_rejectsBeforeUseCase() {
        val useCase = mock(BidNoticeAttachmentContentUseCase::class.java)
        val controller =
            BidNoticeAttachmentContentController(
                useCase,
                mock(BidNoticeAttachmentStreamingResponseFactory::class.java),
                BidNoticeAttachmentStreamingCallableInterceptor(),
            )
        val request = mock(HttpServletRequest::class.java)

        listOf("INLINE", " download ", "", "preview").forEach { value ->
            assertThatThrownBy { controller.getContent(1L, 2L, value, request) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("본문 controller는 자원을 등록한 뒤 응답을 만들고 조립 실패 시 즉시 닫는다")
    fun contentController_responseFactoryFailure_registersThenClosesContent() {
        val useCase = mock(BidNoticeAttachmentContentUseCase::class.java)
        val factory = mock(BidNoticeAttachmentStreamingResponseFactory::class.java)
        val interceptor = mock(BidNoticeAttachmentStreamingCallableInterceptor::class.java)
        val request = mock(HttpServletRequest::class.java)
        val opened = TestOpenedContent("body".toByteArray())
        val content = content(opened = opened)
        val query = BidNoticeAttachmentContentQuery(1L, 2L, BidNoticeAttachmentContentDisposition.ATTACHMENT)
        val failure = IllegalStateException("response assembly failed")
        doReturn(content).`when`(useCase).open(query)
        doThrow(failure).`when`(factory).create(content)

        val controller = BidNoticeAttachmentContentController(useCase, factory, interceptor)

        assertThatThrownBy { controller.getContent(1L, 2L, null, request) }.isSameAs(failure)
        assertThat(opened.closed).isTrue()
        inOrder(useCase, interceptor, factory).apply {
            verify(useCase).open(query)
            verify(interceptor).register(request, content)
            verify(factory).create(content)
        }
    }

    @Test
    @DisplayName("stream 응답은 Backend MIME·길이·nosniff와 정제된 UTF-8 파일명을 구성한다")
    fun responseFactory_contentMetadata_buildsSafeHeaders() {
        val opened = TestOpenedContent("body".toByteArray())
        val response =
            BidNoticeAttachmentStreamingResponseFactory().create(
                content(
                    fileName = "../공고\r\n서\\.pdf",
                    contentLength = 4,
                    disposition = BidNoticeAttachmentContentDisposition.INLINE,
                    opened = opened,
                ),
            )

        assertThat(response.headers.contentType.toString()).isEqualTo("application/pdf")
        assertThat(response.headers.contentLength).isEqualTo(4)
        assertThat(response.headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff")
        val disposition = requireNotNull(response.headers.getFirst(HttpHeaders.CONTENT_DISPOSITION))
        assertThat(disposition).startsWith("inline;")
        assertThat(disposition).doesNotContain("/", "\\", "\r", "\n")

        val output = ByteArrayOutputStream()
        requireNotNull(response.body).writeTo(output)
        assertThat(output.toByteArray()).containsExactly(*"body".toByteArray())
        assertThat(opened.closed).isTrue()
    }

    @Test
    @DisplayName("길이 미상 download는 Content-Length를 만들지 않는다")
    fun responseFactory_missingLength_omitsContentLength() {
        val response = BidNoticeAttachmentStreamingResponseFactory().create(content(contentLength = null))

        assertThat(response.headers.getFirst(HttpHeaders.CONTENT_LENGTH)).isNull()
    }

    @Test
    @DisplayName("stream 전송이 실패해도 원천 resource를 닫고 예외를 보존한다")
    fun responseFactory_transferFailure_closesContent() {
        val opened = TestOpenedContent("body".toByteArray())
        val body = requireNotNull(BidNoticeAttachmentStreamingResponseFactory().create(content(opened = opened)).body)
        val failure = IOException("client disconnected")
        val output =
            object : OutputStream() {
                override fun write(value: Int) = throw failure
            }

        assertThatThrownBy { body.writeTo(output) }.isSameAs(failure)
        assertThat(opened.closed).isTrue()
    }

    @Test
    @DisplayName("응답 header 조립이 실패하면 callback 전에도 원천 resource를 닫는다")
    fun responseFactory_invalidMediaType_closesBeforeStreaming() {
        val opened = TestOpenedContent(ByteArray(0))

        assertThatThrownBy {
            BidNoticeAttachmentStreamingResponseFactory().create(content(contentType = "invalid media type", opened = opened))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(opened.closed).isTrue()
    }

    private fun content(
        fileName: String = "notice.pdf",
        contentType: String = "application/pdf",
        contentLength: Long? = 4,
        disposition: BidNoticeAttachmentContentDisposition = BidNoticeAttachmentContentDisposition.ATTACHMENT,
        opened: TestOpenedContent = TestOpenedContent("body".toByteArray()),
    ) = BidNoticeAttachmentContentResult(
        1L,
        2L,
        fileName,
        contentType,
        contentLength,
        disposition,
        opened,
        BidNoticeAttachmentStreamPermit {},
    )

    private class TestOpenedContent(
        private val bytes: ByteArray,
    ) : BidNoticeAttachmentOpenedContent {
        override val contentLength: Long? = bytes.size.toLong()
        var closed = false
            private set

        override fun transferTo(outputStream: OutputStream): Long {
            outputStream.write(bytes)
            return bytes.size.toLong()
        }

        override fun close() {
            closed = true
        }
    }
}

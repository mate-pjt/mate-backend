package kr.co.mate.mate_api.application.service.bid.attachment

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQuery
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentOpenException
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentQueryPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentContentReadModel
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentListReadModel
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAttachmentPreviewType
import kr.co.mate.mate_api.global.config.properties.BidNoticeAttachmentContentProperties
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.io.OutputStream
import java.net.SocketTimeoutException

class BidNoticeAttachmentServicesTest {
    private val queryPort = mock(BidNoticeAttachmentQueryPort::class.java)
    private val contentPort = mock(BidNoticeAttachmentContentPort::class.java)
    private val properties =
        BidNoticeAttachmentContentProperties(
            pdfPreviewMaxBytes = 50,
            imagePreviewMaxBytes = 20,
            hwpxPreviewMaxBytes = 20,
            spreadsheetPreviewMaxBytes = 10,
        )
    private val policy = BidNoticeAttachmentContentPolicy(properties)
    private val admissionController = BidNoticeAttachmentStreamAdmissionController(properties)
    private val queryService = BidNoticeAttachmentQueryService(queryPort, policy, publicationGuard())
    private val contentService =
        BidNoticeAttachmentContentService(
            queryPort,
            contentPort,
            NaraBidNoticeAttachmentUrlPolicy(),
            policy,
            admissionController,
            publicationGuard(),
        )

    @ParameterizedTest
    @CsvSource(
        "notice.PDF, PDF, application/pdf, 50",
        "photo.PnG, IMAGE, image/png, 20",
        "photo.JPG, IMAGE, image/jpeg, 20",
        "photo.jpeg, IMAGE, image/jpeg, 20",
        "photo.webp, IMAGE, image/webp, 20",
        "document.hwpx, HWPX, application/vnd.hancom.hwpx, 20",
        "sheet.xlsx, SPREADSHEET, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet, 10",
        "archive.zip, NONE, application/octet-stream, NULL",
        "no-extension, NONE, application/octet-stream, NULL",
        "fake.pdf.exe, NONE, application/octet-stream, NULL",
    )
    @DisplayName("파일명의 마지막 확장자만으로 미리보기·MIME·크기 정책을 결정한다")
    fun contentPolicy_fileName_resolvesExactContract(
        fileName: String,
        previewType: BidNoticeAttachmentPreviewType,
        contentType: String,
        maxBytes: String,
    ) {
        val decision = policy.resolve(fileName)

        assertThat(decision.previewType).isEqualTo(previewType)
        assertThat(decision.contentType).isEqualTo(contentType)
        assertThat(decision.inlineMaxBytes).isEqualTo(if (maxBytes == "NULL") null else maxBytes.toLong())
    }

    @Test
    @DisplayName("목록은 URL 없이 파일 표시 정보와 미리보기 유형만 변환한다")
    fun query_existingNotice_mapsStablePublicContract() {
        doReturn(
            BidNoticeAttachmentListReadModel(
                1L,
                listOf(
                    BidNoticeAttachmentListReadModel.Item(11L, 1, "notice.pdf"),
                    BidNoticeAttachmentListReadModel.Item(12L, 5, "source.bin"),
                ),
            ),
        ).`when`(queryPort).findByBidNoticeId(1L)

        val result = queryService.get(BidNoticeAttachmentQuery(1L))

        assertThat(result.bidNoticeId).isEqualTo(1L)
        assertThat(result.attachments.map { it.attachmentId }).containsExactly(11L, 12L)
        assertThat(result.attachments.map { it.fileOrder }).containsExactly(1, 5)
        assertThat(result.attachments.map { it.previewType })
            .containsExactly(BidNoticeAttachmentPreviewType.PDF, BidNoticeAttachmentPreviewType.NONE)
    }

    @Test
    @DisplayName("목록의 0 이하 공고 ID는 DB 조회 전에 C001로 거부한다")
    fun query_invalidId_rejectsBeforeDatabase() {
        assertMateError(GlobalErrorCode.INVALID_INPUT_VALUE) { queryService.get(BidNoticeAttachmentQuery(0)) }
        verifyNoInteractions(queryPort)
    }

    @Test
    @DisplayName("존재하지 않거나 삭제된 공고 목록은 C003이다")
    fun query_missingNotice_returnsNotFound() {
        doReturn(null).`when`(queryPort).findByBidNoticeId(9L)

        assertMateError(GlobalErrorCode.RESOURCE_NOT_FOUND) { queryService.get(BidNoticeAttachmentQuery(9L)) }
    }

    @Test
    @DisplayName("미공개 공고의 첨부 목록은 attachment DB 조회 전에 C003이다")
    fun query_unpublishedNotice_rejectsBeforeAttachmentRead() {
        val unpublishedService = BidNoticeAttachmentQueryService(queryPort, policy, publicationGuard(false))

        assertMateError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            unpublishedService.get(BidNoticeAttachmentQuery(1L))
        }
        verifyNoInteractions(queryPort)
    }

    @Test
    @DisplayName("본문의 0 이하 식별자는 DB·원천 호출 전에 C001로 거부한다")
    fun content_invalidIds_rejectsBeforeDatabaseAndUpstream() {
        listOf(0L to 1L, 1L to 0L, -1L to -1L).forEach { (noticeId, attachmentId) ->
            assertMateError(GlobalErrorCode.INVALID_INPUT_VALUE) {
                contentService.open(contentQuery(noticeId, attachmentId))
            }
        }
        verifyNoInteractions(queryPort, contentPort)
    }

    @Test
    @DisplayName("미공개 공고 본문은 첨부 오류와 원천 I/O보다 먼저 C003이다")
    fun content_unpublishedNotice_rejectsBeforeAttachmentReadAndUpstream() {
        val unpublishedService =
            BidNoticeAttachmentContentService(
                queryPort,
                contentPort,
                NaraBidNoticeAttachmentUrlPolicy(),
                policy,
                admissionController,
                publicationGuard(false),
            )

        assertMateError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            unpublishedService.open(contentQuery())
        }
        verifyNoInteractions(queryPort, contentPort)
    }

    @Test
    @DisplayName("소유 관계가 다르거나 삭제된 첨부파일은 원천 호출 없이 BNA001이다")
    fun content_missingMetadata_returnsAttachmentNotFound() {
        doReturn(null).`when`(queryPort).findContent(1L, 2L)

        assertMateError(BidNoticeAttachmentErrorCode.ATTACHMENT_NOT_FOUND) {
            contentService.open(contentQuery())
        }
        verifyNoInteractions(contentPort)
    }

    @Test
    @DisplayName("지원하지 않는 형식의 inline 요청은 원천 호출 없이 BNA002이다")
    fun content_unsupportedInline_rejectsBeforeUpstream() {
        stubMetadata(fileName = "archive.zip")

        assertMateError(BidNoticeAttachmentErrorCode.INLINE_NOT_SUPPORTED) {
            contentService.open(contentQuery(disposition = BidNoticeAttachmentContentDisposition.INLINE))
        }
        verifyNoInteractions(contentPort)
    }

    @Test
    @DisplayName("저장 URL 계약이 깨졌으면 원천 호출 없이 C006이다")
    fun content_invalidStoredUrl_rejectsBeforeUpstream() {
        stubMetadata(fileUrl = "https://evil.example/file")

        assertMateError(GlobalErrorCode.INTERNAL_SERVER_ERROR) { contentService.open(contentQuery()) }
        verifyNoInteractions(contentPort)
    }

    @Test
    @DisplayName("동시 stream 한도가 찼으면 원천 연결 전에 BNA007로 거부한다")
    fun content_streamCapacityFull_rejectsBeforeUpstream() {
        val constrainedAdmission = BidNoticeAttachmentStreamAdmissionController(properties.copy(maxConcurrentStreams = 1))
        val constrainedService = contentService(constrainedAdmission)
        val heldPermit = constrainedAdmission.acquire()
        stubMetadata()

        try {
            assertMateError(BidNoticeAttachmentErrorCode.STREAM_CAPACITY_EXCEEDED) {
                constrainedService.open(contentQuery())
            }
            verifyNoInteractions(contentPort)
        } finally {
            heldPermit.close()
        }
    }

    @Test
    @DisplayName("원천 개방 실패는 permit을 반환해 다음 요청을 허용한다")
    fun content_upstreamFailure_releasesPermitForNextRequest() {
        val constrainedService =
            contentService(BidNoticeAttachmentStreamAdmissionController(properties.copy(maxConcurrentStreams = 1)))
        val opened = openedContent(4)
        stubMetadata()
        doThrow(BidNoticeAttachmentContentOpenException.BadGateway("bad status"))
            .doReturn(opened)
            .`when`(contentPort)
            .open(openCommand())

        assertMateError(BidNoticeAttachmentErrorCode.UPSTREAM_BAD_GATEWAY) {
            constrainedService.open(contentQuery())
        }
        val result = constrainedService.open(contentQuery())

        assertThat(result.contentLength).isEqualTo(4)
        result.close()
    }

    @Test
    @DisplayName("stream 개방 후 미리보기 검증 실패도 permit을 반환해 다음 요청을 허용한다")
    fun content_previewValidationFailure_releasesPermitForNextRequest() {
        val constrainedService =
            contentService(BidNoticeAttachmentStreamAdmissionController(properties.copy(maxConcurrentStreams = 1)))
        val oversized = openedContent(51)
        val valid = openedContent(50)
        stubMetadata(fileName = "notice.pdf")
        doReturn(oversized, valid).`when`(contentPort).open(openCommand())
        val query = contentQuery(disposition = BidNoticeAttachmentContentDisposition.INLINE)

        assertMateError(BidNoticeAttachmentErrorCode.PREVIEW_SIZE_EXCEEDED) {
            constrainedService.open(query)
        }
        val result = constrainedService.open(query)

        assertThat(oversized.closed).isTrue()
        assertThat(result.contentLength).isEqualTo(50)
        result.close()
    }

    @Test
    @DisplayName("inline 크기가 한도와 같으면 허용하고 결과 소유권을 호출자에게 넘긴다")
    fun content_inlineAtExactLimit_returnsOpenedContentWithoutEarlyClose() {
        stubMetadata(fileName = "notice.pdf")
        val opened = openedContent(50)
        doReturn(opened).`when`(contentPort).open(openCommand())

        val result = contentService.open(contentQuery(disposition = BidNoticeAttachmentContentDisposition.INLINE))

        assertThat(result.contentType).isEqualTo("application/pdf")
        assertThat(result.contentLength).isEqualTo(50)
        assertThat(result.fileName).isEqualTo("notice.pdf")
        assertThat(opened.closed).isFalse()
        result.close()
        assertThat(opened.closed).isTrue()
    }

    @Test
    @DisplayName("inline 크기 누락은 BNA003이고 열린 원천을 즉시 닫는다")
    fun content_inlineMissingLength_closesAndRejects() {
        stubMetadata(fileName = "notice.pdf")
        val opened = openedContent(null)
        doReturn(opened).`when`(contentPort).open(openCommand())

        assertMateError(BidNoticeAttachmentErrorCode.PREVIEW_LENGTH_REQUIRED) {
            contentService.open(contentQuery(disposition = BidNoticeAttachmentContentDisposition.INLINE))
        }
        assertThat(opened.closed).isTrue()
    }

    @Test
    @DisplayName("inline 크기가 한도를 1 byte 넘으면 BNA004이고 열린 원천을 즉시 닫는다")
    fun content_inlineOverLimit_closesAndRejects() {
        stubMetadata(fileName = "sheet.xlsx")
        val opened = openedContent(11)
        doReturn(opened).`when`(contentPort).open(openCommand())

        assertMateError(BidNoticeAttachmentErrorCode.PREVIEW_SIZE_EXCEEDED) {
            contentService.open(contentQuery(disposition = BidNoticeAttachmentContentDisposition.INLINE))
        }
        assertThat(opened.closed).isTrue()
    }

    @Test
    @DisplayName("download는 미지원 형식과 길이 누락도 허용한다")
    fun content_attachmentDisposition_allowsUnsupportedTypeAndMissingLength() {
        stubMetadata(fileName = "archive.zip")
        val opened = openedContent(null)
        doReturn(opened).`when`(contentPort).open(openCommand())

        val result = contentService.open(contentQuery())

        assertThat(result.contentType).isEqualTo("application/octet-stream")
        assertThat(result.contentLength).isNull()
        result.close()
    }

    @Test
    @DisplayName("원천 timeout과 그 외 개방 오류는 서로 다른 API 오류로 번역한다")
    fun content_upstreamFailures_mapExactErrorKinds() {
        stubMetadata()
        doThrow(
            BidNoticeAttachmentContentOpenException.Timeout(SocketTimeoutException()),
            BidNoticeAttachmentContentOpenException.BadGateway("bad status"),
        ).`when`(contentPort).open(openCommand())
        assertMateError(BidNoticeAttachmentErrorCode.UPSTREAM_TIMEOUT) { contentService.open(contentQuery()) }
        assertMateError(BidNoticeAttachmentErrorCode.UPSTREAM_BAD_GATEWAY) { contentService.open(contentQuery()) }
    }

    private fun stubMetadata(
        fileName: String = "notice.pdf",
        fileUrl: String = VALID_URL,
    ) {
        doReturn(BidNoticeAttachmentContentReadModel(1L, 2L, "R26BK000001", "00", fileName, fileUrl))
            .`when`(queryPort)
            .findContent(1L, 2L)
    }

    private fun contentQuery(
        bidNoticeId: Long = 1L,
        attachmentId: Long = 2L,
        disposition: BidNoticeAttachmentContentDisposition = BidNoticeAttachmentContentDisposition.ATTACHMENT,
    ) = BidNoticeAttachmentContentQuery(bidNoticeId, attachmentId, disposition)

    private fun openedContent(length: Long?) = TestOpenedContent(length)

    private fun contentService(admissionController: BidNoticeAttachmentStreamAdmissionController) =
        BidNoticeAttachmentContentService(
            queryPort,
            contentPort,
            NaraBidNoticeAttachmentUrlPolicy(),
            policy,
            admissionController,
            publicationGuard(),
        )

    private fun publicationGuard(published: Boolean = true) = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published })

    private fun openCommand() =
        BidNoticeAttachmentContentOpenCommand(
            bidNoticeId = 1L,
            attachmentId = 2L,
            bidNtceNo = "R26BK000001",
            bidNtceOrd = "00",
            sourceUrl = VALID_URL,
        )

    private fun assertMateError(
        errorCode: kr.co.mate.mate_api.global.exception.ErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(errorCode)
            }
    }

    private class TestOpenedContent(
        override val contentLength: Long?,
    ) : BidNoticeAttachmentOpenedContent {
        var closed: Boolean = false
            private set

        override fun transferTo(outputStream: OutputStream): Long = 0

        override fun close() {
            closed = true
        }
    }

    private companion object {
        const val VALID_URL =
            "https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do?bidPbancNo=R26BK000001&bidPbancOrd=00&fileSeq=1"
    }
}

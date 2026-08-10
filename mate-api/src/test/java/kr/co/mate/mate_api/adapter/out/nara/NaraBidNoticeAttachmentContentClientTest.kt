package kr.co.mate.mate_api.adapter.out.nara

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentOpenException
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import kr.co.mate.mate_api.application.service.bid.attachment.NaraBidNoticeAttachmentUrlPolicy
import kr.co.mate.mate_api.global.config.properties.BidNoticeAttachmentContentProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLConnection
import java.time.Duration
import javax.net.ssl.HttpsURLConnection

class NaraBidNoticeAttachmentContentClientTest {
    @Test
    @DisplayName("운영 Factory는 URI의 URLConnection 생성만 위임하고 연결하지 않는다")
    fun defaultFactory_open_createsConnectionWithoutExternalRequest() {
        val uri = URI("file:/tmp/mat-63-connection-factory-test")

        val connection = DefaultNaraBidNoticeAttachmentConnectionFactory().open(uri)

        assertThat(connection.url.toURI()).isEqualTo(uri)
    }

    @Test
    @DisplayName("정상 응답은 보안 연결 설정과 첫 buffer를 적용하고 resource 소유권을 이전한다")
    fun open_okResponse_configuresConnectionAndReturnsPrefetchedContent() {
        val input = TrackingInputStream("body".toByteArray())
        val connection = httpsConnection(200, input, mapOf("Content-Length" to listOf("4")))
        val factory = ScriptedFactory(connection)
        val client = client(factory, bufferSize = 3)

        val opened = client.open(command())

        assertThat(factory.openedUris).containsExactly(URI(VALID_URL))
        assertThat(opened.contentLength).isEqualTo(4)
        val output = ByteArrayOutputStream()
        assertThat(opened.transferTo(output)).isEqualTo(4)
        assertThat(output.toString(Charsets.UTF_8)).isEqualTo("body")
        assertThat(input.requestedLengths).containsOnly(3)
        verify(connection).instanceFollowRedirects = false
        verify(connection).requestMethod = "GET"
        verify(connection).connectTimeout = 1_250
        verify(connection).readTimeout = 2_500
        verify(connection).useCaches = false
        verify(connection).setRequestProperty("Accept", "*/*")
        verify(connection).setRequestProperty("Accept-Encoding", "identity")
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("상대 redirect는 현재 URI에 해석하고 다음 hop에도 같은 URL 정책을 적용한다")
    fun open_relativeRedirect_opensValidatedTargetAndDisconnectsRedirect() {
        val redirect =
            httpsConnection(
                status = 302,
                headers = mapOf("Location" to listOf("?bidPbancNo=$NOTICE_NO&bidPbancOrd=00&fileSeq=2")),
            )
        val target = httpsConnection(200, ByteArrayInputStream("ok".toByteArray()), mapOf("Content-Length" to listOf("2")))
        val factory = ScriptedFactory(redirect, target)

        val opened = client(factory).open(command())

        assertThat(factory.openedUris.map { it.query })
            .containsExactly(
                "bidPbancNo=$NOTICE_NO&bidPbancOrd=00&fileSeq=1",
                "bidPbancNo=$NOTICE_NO&bidPbancOrd=00&fileSeq=2",
            )
        verify(redirect).disconnect()
        verify(target, never()).disconnect()
        opened.close()
        verify(target).disconnect()
    }

    @Test
    @DisplayName("redirect 대상이 allowlist 밖이면 두 번째 연결 전에 거부하고 현재 연결을 닫는다")
    fun open_unsafeRedirect_rejectsBeforeOpeningTarget() {
        val redirect = httpsConnection(302, headers = mapOf("Location" to listOf("https://evil.example/file")))
        val factory = ScriptedFactory(redirect)

        assertBadGateway { client(factory).open(command()) }

        assertThat(factory.openedUris).containsExactly(URI(VALID_URL))
        verify(redirect).disconnect()
    }

    @Test
    @DisplayName("redirect 한도를 넘으면 마지막 redirect 연결도 닫고 실패한다")
    fun open_redirectBeyondLimit_disconnectsEveryOpenedConnection() {
        val first =
            httpsConnection(
                302,
                headers = mapOf("Location" to listOf("$PATH?bidPbancNo=$NOTICE_NO&bidPbancOrd=00&fileSeq=2")),
            )
        val second =
            httpsConnection(
                307,
                headers = mapOf("Location" to listOf("$PATH?bidPbancNo=$NOTICE_NO&bidPbancOrd=00&fileSeq=3")),
            )
        val factory = ScriptedFactory(first, second)

        assertBadGateway { client(factory, maxRedirects = 1).open(command()) }

        assertThat(factory.openedUris).hasSize(2)
        verify(first).disconnect()
        verify(second).disconnect()
    }

    @Test
    @DisplayName("Location 없는 redirect는 즉시 실패하고 연결을 닫는다")
    fun open_redirectWithoutLocation_disconnectsAndFails() {
        val connection = httpsConnection(301)

        assertBadGateway { client(ScriptedFactory(connection)).open(command()) }

        verify(connection).disconnect()
    }

    @Test
    @DisplayName("일시 HTTP 상태는 사용자 응답 시작 전에 재시도하고 성공할 수 있다")
    fun open_retryableStatus_retriesThenReturnsSuccess() {
        val unavailable = httpsConnection(503)
        val success = httpsConnection(200, ByteArrayInputStream("ok".toByteArray()))
        val factory = ScriptedFactory(unavailable, success)

        val opened = client(factory, maxAttempts = 2).open(command())

        assertThat(factory.openedUris).hasSize(2)
        verify(unavailable).disconnect()
        opened.close()
        verify(success).disconnect()
    }

    @ParameterizedTest
    @ValueSource(ints = [408, 429, 500, 502, 503, 504])
    @DisplayName("재시도 가능한 상태가 소진되면 BNA006 원인의 BadGateway로 실패한다")
    fun open_retryableStatusExhausted_throwsBadGateway(status: Int) {
        val first = httpsConnection(status)
        val second = httpsConnection(status)
        val factory = ScriptedFactory(first, second)

        assertBadGateway { client(factory, maxAttempts = 2).open(command()) }

        assertThat(factory.openedUris).hasSize(2)
        verify(first).disconnect()
        verify(second).disconnect()
    }

    @Test
    @DisplayName("404 같은 비재시도 상태는 추가 연결 없이 실패한다")
    fun open_nonRetryableStatus_failsWithoutRetry() {
        val connection = httpsConnection(404)
        val factory = ScriptedFactory(connection)

        assertBadGateway { client(factory, maxAttempts = 3).open(command()) }

        assertThat(factory.openedUris).hasSize(1)
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("response header timeout이 소진되면 Timeout으로 구분하고 매 연결을 닫는다")
    fun open_timeoutExhausted_throwsTimeoutAndDisconnects() {
        val first = httpsConnection(200).also { doThrow(SocketTimeoutException("first")).`when`(it).responseCode }
        val second = httpsConnection(200).also { doThrow(SocketTimeoutException("second")).`when`(it).responseCode }
        val factory = ScriptedFactory(first, second)

        assertThatThrownBy { client(factory, maxAttempts = 2).open(command()) }
            .isInstanceOf(BidNoticeAttachmentContentOpenException.Timeout::class.java)
        verify(first).disconnect()
        verify(second).disconnect()
    }

    @Test
    @DisplayName("일반 연결 I/O 오류는 재시도 후 성공할 수 있다")
    fun open_ioFailure_retriesThenReturnsSuccess() {
        val failed = httpsConnection(200).also { doThrow(IOException("connection reset")).`when`(it).responseCode }
        val success = httpsConnection(200, ByteArrayInputStream("ok".toByteArray()))
        val factory = ScriptedFactory(failed, success)

        val opened = client(factory, maxAttempts = 2).open(command())

        assertThat(factory.openedUris).hasSize(2)
        verify(failed).disconnect()
        opened.close()
    }

    @Test
    @DisplayName("첫 buffer 읽기 I/O 오류는 연결을 닫고 다음 시도에서 복구할 수 있다")
    fun open_prefetchFailure_disconnectsAndRetries() {
        val failingInput =
            object : InputStream() {
                override fun read(): Int = throw IOException("prefetch failed")

                override fun read(
                    target: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = throw IOException("prefetch failed")
            }
        val failed = httpsConnection(200, failingInput)
        val success = httpsConnection(200, ByteArrayInputStream("ok".toByteArray()))
        val factory = ScriptedFactory(failed, success)

        val opened = client(factory, maxAttempts = 2).open(command())

        verify(failed).disconnect()
        opened.close()
    }

    @Test
    @DisplayName("HTTPS URI가 비 HTTPS connection을 만들면 해당 connection을 닫고 실패한다")
    fun open_nonHttpsConnection_disconnectsAndFails() {
        val connection = mock(HttpURLConnection::class.java)

        assertBadGateway { client(ScriptedFactory(connection)).open(command()) }

        verify(connection).disconnect()
    }

    @Test
    @DisplayName("identity가 아닌 압축 응답은 길이 검산 전에 거부하고 연결을 닫는다")
    fun open_compressedResponse_disconnectsAndFails() {
        val connection = httpsConnection(200, headers = mapOf("Content-Encoding" to listOf("gzip")))

        assertBadGateway { client(ScriptedFactory(connection)).open(command()) }

        verify(connection).disconnect()
        verify(connection, never()).inputStream
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "-1", "abc", "1,2", "9223372036854775808"])
    @DisplayName("비정상 Content-Length는 body를 열기 전에 거부한다")
    fun open_invalidContentLength_rejectsBeforeBody(value: String) {
        val connection = httpsConnection(200, headers = mapOf("Content-Length" to listOf(value)))

        assertBadGateway { client(ScriptedFactory(connection)).open(command()) }

        verify(connection, never()).inputStream
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("중복 Content-Length는 값이 같아도 거부한다")
    fun open_duplicateContentLength_rejectsBeforeBody() {
        val connection = httpsConnection(200, headers = mapOf("Content-Length" to listOf("2", "2")))

        assertBadGateway { client(ScriptedFactory(connection)).open(command()) }

        verify(connection, never()).inputStream
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("Content-Length가 없으면 길이 미상 stream으로 허용한다")
    fun open_missingContentLength_returnsUnknownLengthContent() {
        val connection = httpsConnection(200, ByteArrayInputStream("ok".toByteArray()))

        val opened = client(ScriptedFactory(connection)).open(command())

        assertThat(opened.contentLength).isNull()
        opened.close()
    }

    @Test
    @DisplayName("Content-Length가 양수인데 첫 읽기부터 EOF면 연결을 닫고 실패한다")
    fun open_emptyBodyWithPositiveLength_disconnectsAndFails() {
        val registry = SimpleMeterRegistry()
        val connection =
            httpsConnection(
                200,
                ByteArrayInputStream(ByteArray(0)),
                mapOf("Content-Length" to listOf("1")),
            )

        assertBadGateway { client(ScriptedFactory(connection), maxAttempts = 1, meterRegistry = registry).open(command()) }

        assertThat(lengthMismatchCount(registry)).isOne()
        assertThat(activeStreams(registry)).isZero()
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("첫 buffer가 Content-Length를 초과하면 활성 stream을 만들지 않고 불일치를 기록한다")
    fun open_prefetchedBytesExceedContentLength_recordsMismatchWithoutOpeningStream() {
        val registry = SimpleMeterRegistry()
        val connection =
            httpsConnection(
                200,
                ByteArrayInputStream("ab".toByteArray()),
                mapOf("Content-Length" to listOf("1")),
            )

        assertBadGateway { client(ScriptedFactory(connection), maxAttempts = 1, meterRegistry = registry).open(command()) }

        assertThat(lengthMismatchCount(registry)).isOne()
        assertThat(activeStreams(registry)).isZero()
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("Content-Length 0과 빈 body는 정상 resource이며 close 전에는 연결을 유지한다")
    fun open_emptyBodyWithZeroLength_returnsOwnedContent() {
        val connection =
            httpsConnection(
                200,
                ByteArrayInputStream(ByteArray(0)),
                mapOf("Content-Length" to listOf("0")),
            )

        val opened = client(ScriptedFactory(connection)).open(command())

        assertThat(opened.contentLength).isZero()
        verify(connection, never()).disconnect()
        opened.close()
        verify(connection).disconnect()
    }

    private fun client(
        factory: NaraBidNoticeAttachmentConnectionFactory,
        bufferSize: Int = 4,
        maxRedirects: Int = 3,
        maxAttempts: Int = 2,
        meterRegistry: SimpleMeterRegistry = SimpleMeterRegistry(),
    ) = NaraBidNoticeAttachmentContentClient(
        properties =
            BidNoticeAttachmentContentProperties(
                bufferSize = bufferSize,
                connectTimeout = Duration.ofMillis(1_250),
                readTimeout = Duration.ofMillis(2_500),
                maxRedirects = maxRedirects,
                maxOpenAttempts = maxAttempts,
            ),
        urlPolicy = NaraBidNoticeAttachmentUrlPolicy(),
        connectionFactory = factory,
        streamingMetrics = BidNoticeAttachmentStreamingMetrics(meterRegistry),
    )

    private fun activeStreams(registry: SimpleMeterRegistry): Double = registry.get(ACTIVE_STREAM_METRIC).gauge().value()

    private fun lengthMismatchCount(registry: SimpleMeterRegistry): Double = registry.get(LENGTH_MISMATCH_METRIC).counter().count()

    private fun command() =
        BidNoticeAttachmentContentOpenCommand(
            bidNoticeId = 1L,
            attachmentId = 2L,
            bidNtceNo = NOTICE_NO,
            bidNtceOrd = "00",
            sourceUrl = VALID_URL,
        )

    private fun httpsConnection(
        status: Int,
        input: InputStream = ByteArrayInputStream(ByteArray(0)),
        headers: Map<String, List<String>> = emptyMap(),
    ): HttpsURLConnection =
        mock(HttpsURLConnection::class.java).also { connection ->
            doReturn(status).`when`(connection).responseCode
            doReturn(headers).`when`(connection).headerFields
            doReturn(input).`when`(connection).inputStream
            headers.forEach { (name, values) ->
                doReturn(values.firstOrNull()).`when`(connection).getHeaderField(name)
            }
        }

    private fun assertBadGateway(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOf(BidNoticeAttachmentContentOpenException.BadGateway::class.java)
    }

    private class ScriptedFactory(
        vararg connections: URLConnection,
    ) : NaraBidNoticeAttachmentConnectionFactory {
        private val remaining = ArrayDeque(connections.toList())
        val openedUris = mutableListOf<URI>()

        override fun open(uri: URI): URLConnection {
            openedUris += uri
            return remaining.removeFirst()
        }
    }

    private class TrackingInputStream(
        bytes: ByteArray,
    ) : InputStream() {
        private val delegate = ByteArrayInputStream(bytes)
        val requestedLengths = mutableListOf<Int>()

        override fun read(): Int = delegate.read()

        override fun read(
            target: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            requestedLengths += length
            return delegate.read(target, offset, length)
        }

        override fun close() = delegate.close()
    }

    private companion object {
        const val ACTIVE_STREAM_METRIC = "mate.bid.notice.attachment.stream.active"
        const val LENGTH_MISMATCH_METRIC = "mate.bid.notice.attachment.stream.length_mismatch"
        const val NOTICE_NO = "R26BK000001"
        const val PATH = "/pn/pnp/pnpe/UntyAtchFile/downloadFile.do"
        const val VALID_URL =
            "https://www.g2b.go.kr$PATH?bidPbancNo=$NOTICE_NO&bidPbancOrd=00&fileSeq=1"
    }
}

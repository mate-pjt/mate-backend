package kr.co.mate.mate_api.adapter.out.nara

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.net.ssl.HttpsURLConnection

class NaraBidNoticeAttachmentOpenedContentTest {
    @Test
    @DisplayName("prefetch byte와 나머지 원천 stream을 순서대로 고정 buffer로 전송한다")
    fun transferTo_prefetchedAndRemainingBytes_writesInOrderWithFixedBuffer() {
        val connection = mock(HttpsURLConnection::class.java)
        val input = RecordingInputStream("defghijk".toByteArray())
        val registry = SimpleMeterRegistry()
        val content = content(connection, input, "abc".toByteArray(), bufferSize = 4, contentLength = 11, registry = registry)
        val output = ByteArrayOutputStream()

        assertThat(activeStreams(registry)).isOne()

        val transferred = content.transferTo(output)

        assertThat(transferred).isEqualTo(11)
        assertThat(output.toString(Charsets.UTF_8)).isEqualTo("abcdefghijk")
        assertThat(input.requestedLengths).containsOnly(4)
        assertThat(input.closed).isTrue()
        assertThat(activeStreams(registry)).isZero()
        assertThat(durationCount(registry, "success")).isOne()
        assertThat(durationCount(registry, "failure")).isZero()
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("원천 stream은 한 번만 전송할 수 있고 중복 close는 실제 resource를 다시 닫지 않는다")
    fun transferTo_secondCall_rejectsAndCloseRemainsIdempotent() {
        val connection = mock(HttpsURLConnection::class.java)
        val input = RecordingInputStream("body".toByteArray())
        val content = content(connection, input, ByteArray(0), contentLength = 4)

        content.transferTo(ByteArrayOutputStream())
        content.close()
        content.close()

        assertThatThrownBy { content.transferTo(ByteArrayOutputStream()) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(input.closeCount).isOne()
        verify(connection, times(1)).disconnect()
    }

    @Test
    @DisplayName("실제 byte가 Content-Length보다 짧으면 예외를 내고 resource를 닫는다")
    fun transferTo_shortBody_throwsAndCloses() {
        val connection = mock(HttpsURLConnection::class.java)
        val input = RecordingInputStream("c".toByteArray())
        val registry = SimpleMeterRegistry()
        val content = content(connection, input, "ab".toByteArray(), contentLength = 4, registry = registry)

        assertThatThrownBy { content.transferTo(ByteArrayOutputStream()) }
            .isInstanceOf(IOException::class.java)
            .hasMessageContaining("Content-Length")
        assertThat(input.closed).isTrue()
        assertThat(activeStreams(registry)).isZero()
        assertThat(lengthMismatchCount(registry)).isOne()
        assertThat(durationCount(registry, "failure")).isOne()
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("실제 byte가 Content-Length보다 크면 초과 chunk를 쓰기 전에 차단한다")
    fun transferTo_longBody_rejectsBeforeOverflowWrite() {
        val connection = mock(HttpsURLConnection::class.java)
        val input = RecordingInputStream("cde".toByteArray())
        val registry = SimpleMeterRegistry()
        val content = content(connection, input, "ab".toByteArray(), bufferSize = 4, contentLength = 4, registry = registry)
        val output = ByteArrayOutputStream()

        assertThatThrownBy { content.transferTo(output) }
            .isInstanceOf(IOException::class.java)
            .hasMessageContaining("보다 큽니다")
        assertThat(output.toString(Charsets.UTF_8)).isEqualTo("ab")
        assertThat(input.closed).isTrue()
        assertThat(activeStreams(registry)).isZero()
        assertThat(lengthMismatchCount(registry)).isOne()
        assertThat(durationCount(registry, "failure")).isOne()
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("사용자 output 전송이 실패해도 원천 stream과 connection을 닫고 원래 예외를 보존한다")
    fun transferTo_outputFailure_closesAndRethrowsOriginalFailure() {
        val connection = mock(HttpsURLConnection::class.java)
        val input = RecordingInputStream("remaining".toByteArray())
        val registry = SimpleMeterRegistry()
        val content = content(connection, input, "prefetched".toByteArray(), contentLength = null, registry = registry)
        val failure = IOException("client disconnected")
        val output =
            object : OutputStream() {
                override fun write(value: Int) = throw failure

                override fun write(
                    bytes: ByteArray,
                    offset: Int,
                    length: Int,
                ) = throw failure
            }

        assertThatThrownBy { content.transferTo(output) }.isSameAs(failure)
        assertThat(input.closed).isTrue()
        assertThat(activeStreams(registry)).isZero()
        assertThat(durationCount(registry, "failure")).isOne()
        verify(connection).disconnect()
    }

    @Test
    @DisplayName("전송 전에 닫아도 실패 관찰을 한 번 기록하고 활성 수를 복구한다")
    fun close_beforeTransfer_recordsFailureOnceAndRestoresGauge() {
        val connection = mock(HttpsURLConnection::class.java)
        val registry = SimpleMeterRegistry()
        val content =
            content(
                connection,
                RecordingInputStream("body".toByteArray()),
                ByteArray(0),
                contentLength = 4,
                registry = registry,
            )

        content.close()
        content.close()

        assertThat(activeStreams(registry)).isZero()
        assertThat(durationCount(registry, "success")).isZero()
        assertThat(durationCount(registry, "failure")).isOne()
        verify(connection, times(1)).disconnect()
    }

    @Test
    @DisplayName("원천 stream close가 실패해도 connection은 반드시 disconnect한다")
    fun close_inputCloseFailure_stillDisconnects() {
        val connection = mock(HttpsURLConnection::class.java)
        val input =
            object : InputStream() {
                override fun read(): Int = -1

                override fun close() = throw IOException("close failed")
            }
        val content = content(connection, input, ByteArray(0), contentLength = 0)

        content.close()

        verify(connection).disconnect()
    }

    private fun content(
        connection: HttpsURLConnection,
        input: InputStream,
        prefetched: ByteArray,
        bufferSize: Int = 4,
        contentLength: Long?,
        registry: SimpleMeterRegistry = SimpleMeterRegistry(),
    ) = NaraBidNoticeAttachmentOpenedContent(
        command = BidNoticeAttachmentContentOpenCommand(1L, 2L, "R26BK000001", "00", "redacted"),
        connection = connection,
        inputStream = input,
        prefetched = prefetched,
        bufferSize = bufferSize,
        contentLength = contentLength,
        streamObservation = BidNoticeAttachmentStreamingMetrics(registry).opened(),
    )

    private fun activeStreams(registry: SimpleMeterRegistry): Double = registry.get(ACTIVE_STREAM_METRIC).gauge().value()

    private fun durationCount(
        registry: SimpleMeterRegistry,
        outcome: String,
    ): Long =
        registry
            .get(DURATION_METRIC)
            .tag("outcome", outcome)
            .timer()
            .count()

    private fun lengthMismatchCount(registry: SimpleMeterRegistry): Double = registry.get(LENGTH_MISMATCH_METRIC).counter().count()

    private class RecordingInputStream(
        bytes: ByteArray,
    ) : InputStream() {
        private val delegate = ByteArrayInputStream(bytes)
        val requestedLengths = mutableListOf<Int>()
        var closeCount = 0
            private set
        val closed: Boolean
            get() = closeCount > 0

        override fun read(): Int = delegate.read()

        override fun read(
            target: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            requestedLengths += length
            return delegate.read(target, offset, length)
        }

        override fun close() {
            closeCount++
            delegate.close()
        }
    }

    private companion object {
        const val ACTIVE_STREAM_METRIC = "mate.bid.notice.attachment.stream.active"
        const val LENGTH_MISMATCH_METRIC = "mate.bid.notice.attachment.stream.length_mismatch"
        const val DURATION_METRIC = "mate.bid.notice.attachment.stream.duration"
    }
}

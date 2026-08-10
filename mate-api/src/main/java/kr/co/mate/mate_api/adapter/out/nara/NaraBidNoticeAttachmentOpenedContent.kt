package kr.co.mate.mate_api.adapter.out.nara

import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

/**
 * 나라장터 HTTP 응답과 body stream을 함께 소유하며 사용자 output으로 한 번만 전송한다.
 *
 * 전송 성공, 원천 오류와 사용자 연결 종료 모두 같은 `close` 경로를 사용한다.
 */
internal class NaraBidNoticeAttachmentOpenedContent(
    private val command: BidNoticeAttachmentContentOpenCommand,
    private val connection: HttpsURLConnection,
    private val inputStream: InputStream,
    private val prefetched: ByteArray,
    private val bufferSize: Int,
    override val contentLength: Long?,
    private val streamObservation: BidNoticeAttachmentStreamingMetrics.StreamObservation,
) : BidNoticeAttachmentOpenedContent {
    private val closed = AtomicBoolean(false)
    private val transferred = AtomicBoolean(false)
    private val transferSucceeded = AtomicBoolean(false)

    /** 첫 buffer와 나머지 stream을 순서대로 복사하고 원천 길이와 실제 전송량을 검산한다. */
    override fun transferTo(outputStream: OutputStream): Long {
        check(transferred.compareAndSet(false, true)) { "첨부파일 원천 stream은 한 번만 전송할 수 있습니다." }
        val startedAt = System.nanoTime()
        var transferredBytes = 0L
        try {
            if (prefetched.isNotEmpty()) {
                val nextTransferredBytes = calculateNextTransferredBytes(transferredBytes, prefetched.size)
                outputStream.write(prefetched)
                transferredBytes = nextTransferredBytes
            }
            val buffer = ByteArray(bufferSize)
            while (true) {
                val readCount = inputStream.read(buffer)
                if (readCount < 0) break
                val nextTransferredBytes = calculateNextTransferredBytes(transferredBytes, readCount)
                outputStream.write(buffer, 0, readCount)
                transferredBytes = nextTransferredBytes
            }
            // 전송 시작 뒤 발견한 불일치는 HTTP status를 바꿀 수 없으므로 연결 종료와 로그로만 남긴다.
            if (contentLength != null && transferredBytes != contentLength) {
                streamObservation.recordLengthMismatch()
                throw IOException("원천 서버 본문 길이가 Content-Length와 다릅니다.")
            }
            outputStream.flush()
            transferSucceeded.set(true)
            AppLog.info(
                log,
                "BID_NOTICE_ATTACHMENT_STREAM_COMPLETED",
                "bidNoticeId=${command.bidNoticeId}, attachmentId=${command.attachmentId}, " +
                    "bytes=$transferredBytes, elapsedMs=${elapsedMillis(startedAt)}",
            )
            return transferredBytes
        } catch (ex: Exception) {
            AppLog.warn(
                log,
                "BID_NOTICE_ATTACHMENT_STREAM_FAILED",
                "bidNoticeId=${command.bidNoticeId}, attachmentId=${command.attachmentId}, " +
                    "bytes=$transferredBytes, elapsedMs=${elapsedMillis(startedAt)}",
                ex,
            )
            throw ex
        } finally {
            close()
        }
    }

    /** 중복 호출에도 실제 원천 stream과 connection은 정확히 한 번만 닫는다. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { inputStream.close() }
        try {
            connection.disconnect()
        } finally {
            streamObservation.close(transferSucceeded.get())
        }
    }

    private fun elapsedMillis(startedAt: Long): Long = (System.nanoTime() - startedAt) / 1_000_000L

    /** 다음 chunk를 쓰기 전에 누적량 overflow와 원천 Content-Length 초과를 차단한다. */
    private fun calculateNextTransferredBytes(
        transferredBytes: Long,
        chunkSize: Int,
    ): Long {
        val nextTransferredBytes =
            try {
                Math.addExact(transferredBytes, chunkSize.toLong())
            } catch (exception: ArithmeticException) {
                throw IOException("첨부파일 전송량을 계산할 수 없습니다.", exception)
            }
        if (contentLength != null && nextTransferredBytes > contentLength) {
            streamObservation.recordLengthMismatch()
            throw IOException("원천 서버 본문 길이가 Content-Length보다 큽니다.")
        }
        return nextTransferredBytes
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraBidNoticeAttachmentOpenedContent::class.java)
    }
}

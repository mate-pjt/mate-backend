package kr.co.mate.mate_api.global.config.properties

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated
import java.time.Duration

/** 첨부파일 미리보기 크기, streaming buffer와 나라장터 연결 제한을 관리한다. */
@Validated
@ConfigurationProperties(prefix = "mate.bid-notice.attachment-content")
data class BidNoticeAttachmentContentProperties(
    @field:Min(1)
    val pdfPreviewMaxBytes: Long = 50L * MEBIBYTE,
    @field:Min(1)
    val imagePreviewMaxBytes: Long = 20L * MEBIBYTE,
    @field:Min(1)
    val hwpxPreviewMaxBytes: Long = 20L * MEBIBYTE,
    @field:Min(1)
    val spreadsheetPreviewMaxBytes: Long = 10L * MEBIBYTE,
    @field:Min(1)
    @field:Max(MAX_BUFFER_SIZE.toLong())
    val bufferSize: Int = 16 * 1024,
    val connectTimeout: Duration = Duration.ofSeconds(5),
    val readTimeout: Duration = Duration.ofSeconds(30),
    @field:Min(0)
    @field:Max(10)
    val maxRedirects: Int = 3,
    @field:Min(1)
    @field:Max(3)
    val maxOpenAttempts: Int = 2,
    @field:Min(1)
    @field:Max(MAX_CONCURRENT_STREAMS_LIMIT.toLong())
    val maxConcurrentStreams: Int = 8,
) {
    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "connectTimeout must be at least 1ms")
    fun isConnectTimeoutAtLeastOneMillisecond(): Boolean = connectTimeout >= Duration.ofMillis(1)

    @Suppress("unused")
    @jakarta.validation.constraints.AssertTrue(message = "readTimeout must be at least 1ms")
    fun isReadTimeoutAtLeastOneMillisecond(): Boolean = readTimeout >= Duration.ofMillis(1)

    companion object {
        const val MAX_BUFFER_SIZE: Int = 1024 * 1024
        const val MAX_CONCURRENT_STREAMS_LIMIT: Int = 256
        private const val MEBIBYTE = 1024 * 1024
    }
}

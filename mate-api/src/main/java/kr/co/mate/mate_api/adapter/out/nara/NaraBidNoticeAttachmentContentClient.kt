package kr.co.mate.mate_api.adapter.out.nara

import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentOpenException
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentContentPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentContentOpenCommand
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.application.service.bid.attachment.NaraBidNoticeAttachmentUrlPolicy
import kr.co.mate.mate_api.global.config.properties.BidNoticeAttachmentContentProperties
import org.springframework.stereotype.Component
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLConnection
import java.time.Duration
import javax.net.ssl.HttpsURLConnection

/** 나라장터 첨부파일 연결, 제한된 재시도, redirect와 응답 header 검증을 담당한다. */
@Component
class NaraBidNoticeAttachmentContentClient(
    private val properties: BidNoticeAttachmentContentProperties,
    private val urlPolicy: NaraBidNoticeAttachmentUrlPolicy,
    private val connectionFactory: NaraBidNoticeAttachmentConnectionFactory,
    private val streamingMetrics: BidNoticeAttachmentStreamingMetrics,
) : BidNoticeAttachmentContentPort {
    /** 첫 buffer를 안전하게 읽은 resource를 반환하기 전까지만 일시 오류를 재시도한다. */
    override fun open(command: BidNoticeAttachmentContentOpenCommand): BidNoticeAttachmentOpenedContent {
        var lastFailure: Throwable? = null
        repeat(properties.maxOpenAttempts) { attempt ->
            try {
                return openOnce(command)
            } catch (ex: SocketTimeoutException) {
                lastFailure = ex
                if (attempt == properties.maxOpenAttempts - 1) {
                    throw BidNoticeAttachmentContentOpenException.Timeout(ex)
                }
            } catch (ex: RetryableUpstreamException) {
                lastFailure = ex
                if (attempt == properties.maxOpenAttempts - 1) {
                    throw BidNoticeAttachmentContentOpenException.BadGateway(ex.message ?: "원천 서버 일시 오류", ex)
                }
            } catch (ex: IOException) {
                lastFailure = ex
                if (attempt == properties.maxOpenAttempts - 1) {
                    throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 연결 오류", ex)
                }
            }
        }
        throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 연결 오류", lastFailure)
    }

    /** 자동 redirect 없이 각 응답을 검증하고 상대 Location을 현재 URI 기준으로 해석한다. */
    private fun openOnce(command: BidNoticeAttachmentContentOpenCommand): BidNoticeAttachmentOpenedContent {
        var currentUri = parseUri(command.sourceUrl)
        var redirectCount = 0
        while (true) {
            validateUri(currentUri, command)
            val connection = openConnection(currentUri)
            var inputStream: InputStream? = null
            var ownershipTransferred = false
            try {
                val status = connection.responseCode
                if (status in REDIRECT_STATUSES) {
                    if (redirectCount >= properties.maxRedirects) {
                        throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 redirect 횟수를 초과했습니다.")
                    }
                    val location =
                        connection.getHeaderField(HttpHeaders.LOCATION)
                            ?: throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 redirect 위치가 없습니다.")
                    currentUri = resolveRedirect(currentUri, location)
                    validateUri(currentUri, command)
                    redirectCount++
                    continue
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    if (status in RETRYABLE_STATUSES) throw RetryableUpstreamException("원천 서버 일시 오류 status=$status")
                    throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 응답 상태가 올바르지 않습니다. status=$status")
                }
                validateContentEncoding(connection)
                val contentLength = parseContentLength(connection)
                inputStream = connection.inputStream
                val prefetched = prefetch(inputStream, contentLength, properties.bufferSize)
                val streamObservation = streamingMetrics.opened()
                val content =
                    NaraBidNoticeAttachmentOpenedContent(
                        command = command,
                        connection = connection,
                        inputStream = inputStream,
                        prefetched = prefetched,
                        bufferSize = properties.bufferSize,
                        contentLength = contentLength,
                        streamObservation = streamObservation,
                    )
                ownershipTransferred = true
                return content
            } finally {
                // redirect, 검증 실패와 재시도에서는 Client가 아직 가진 연결을 즉시 정리한다.
                if (!ownershipTransferred) {
                    runCatching { inputStream?.close() }
                    connection.disconnect()
                }
            }
        }
    }

    private fun openConnection(uri: URI): HttpsURLConnection {
        val connection = connectionFactory.open(uri)
        if (connection !is HttpsURLConnection) {
            closeUnexpectedConnection(connection)
            throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 연결 scheme이 올바르지 않습니다.")
        }
        return connection.apply {
            instanceFollowRedirects = false
            requestMethod = "GET"
            connectTimeout = properties.connectTimeout.toTimeoutMillis()
            readTimeout = properties.readTimeout.toTimeoutMillis()
            useCaches = false
            setRequestProperty(HttpHeaders.ACCEPT, "*/*")
            // 압축된 body는 원천 Content-Length와 실제 전송 byte 의미가 달라질 수 있다.
            setRequestProperty(HttpHeaders.ACCEPT_ENCODING, "identity")
        }
    }

    /** 최초 URL과 모든 redirect에 같은 allowlist와 query 중복·디코딩 방어를 적용한다. */
    private fun validateUri(
        uri: URI,
        command: BidNoticeAttachmentContentOpenCommand,
    ) {
        val validationError = urlPolicy.validate(uri.toASCIIString(), command.bidNtceNo, command.bidNtceOrd)
        if (validationError != null) {
            throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 URL 계약이 올바르지 않습니다.")
        }
    }

    private fun parseUri(value: String): URI =
        runCatching { URI(value) }
            .getOrElse { throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 URL 형식이 올바르지 않습니다.") }

    /** 상대 Location을 현재 URI 기준으로 해석하고 query-only 참조에서는 현재 파일 경로를 보존한다. */
    private fun resolveRedirect(
        currentUri: URI,
        location: String,
    ): URI {
        val redirectUri =
            runCatching { URI(location) }
                .getOrElse { throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 redirect 형식이 올바르지 않습니다.") }
        if (redirectUri.scheme == null &&
            redirectUri.rawAuthority == null &&
            redirectUri.rawPath.isEmpty() &&
            redirectUri.rawQuery != null
        ) {
            // URI.resolve("?query")는 마지막 path segment를 제거하므로 검증된 현재 resource URI에 raw 참조를 직접 결합한다.
            return runCatching {
                URI(currentUri.toASCIIString().substringBefore('?') + redirectUri.toASCIIString())
            }.getOrElse {
                throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 redirect 형식이 올바르지 않습니다.")
            }
        }
        return currentUri.resolve(redirectUri)
    }

    /** identity 요청을 무시한 압축 응답은 길이 검산이 불가능하므로 계약 오류로 거부한다. */
    private fun validateContentEncoding(connection: HttpURLConnection) {
        val contentEncoding = connection.getHeaderField(HttpHeaders.CONTENT_ENCODING)
        if (contentEncoding != null && !contentEncoding.equals("identity", ignoreCase = true)) {
            throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버가 압축된 본문을 반환했습니다.")
        }
    }

    /** 중복되거나 숫자가 아닌 Content-Length는 추측하지 않고 원천 응답 오류로 처리한다. */
    private fun parseContentLength(connection: HttpURLConnection): Long? {
        val values =
            connection.headerFields
                .filterKeys { it?.equals(HttpHeaders.CONTENT_LENGTH, ignoreCase = true) == true }
                .values
                .flatten()
                .flatMap { it.split(',') }
                .map(String::trim)
        if (values.isEmpty()) return null
        if (values.size != 1 || values.single().isEmpty() || values.single().any { !it.isDigit() }) {
            throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 Content-Length가 올바르지 않습니다.")
        }
        return values.single().toLongOrNull()
            ?: throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 Content-Length가 올바르지 않습니다.")
    }

    /** body 전송 전에 첫 읽기 오류를 감지해 사용자 응답 시작 전 재시도할 수 있게 한다. */
    private fun prefetch(
        inputStream: InputStream,
        contentLength: Long?,
        bufferSize: Int,
    ): ByteArray {
        val buffer = ByteArray(bufferSize)
        val readCount = inputStream.read(buffer)
        if (readCount < 0) {
            if (contentLength != null && contentLength != 0L) {
                streamingMetrics.recordLengthMismatch()
                throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 본문 길이가 Content-Length와 다릅니다.")
            }
            return EMPTY_BYTES
        }
        if (contentLength != null && readCount.toLong() > contentLength) {
            streamingMetrics.recordLengthMismatch()
            throw BidNoticeAttachmentContentOpenException.BadGateway("원천 서버 본문 길이가 Content-Length와 다릅니다.")
        }
        return buffer.copyOf(readCount)
    }

    private fun closeUnexpectedConnection(connection: URLConnection) {
        if (connection is HttpURLConnection) connection.disconnect()
    }

    /** HttpURLConnection의 0ms가 무제한이므로 검증을 우회한 값도 1ms 미만이면 거부한다. */
    private fun Duration.toTimeoutMillis(): Int {
        val millis = toMillis()
        require(millis >= 1L) { "첨부파일 원천 timeout은 1ms 이상이어야 합니다." }
        return millis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private class RetryableUpstreamException(
        message: String,
    ) : IOException(message)

    private object HttpHeaders {
        const val ACCEPT = "Accept"
        const val ACCEPT_ENCODING = "Accept-Encoding"
        const val CONTENT_ENCODING = "Content-Encoding"
        const val CONTENT_LENGTH = "Content-Length"
        const val LOCATION = "Location"
    }

    private companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val RETRYABLE_STATUSES = setOf(408, 429, 500, 502, 503, 504)
    }
}

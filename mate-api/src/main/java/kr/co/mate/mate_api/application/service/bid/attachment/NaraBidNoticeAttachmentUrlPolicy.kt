package kr.co.mate.mate_api.application.service.bid.attachment

import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * 나라장터 일반 첨부파일 URL의 저장·전송 허용 범위와 공고 식별값을 함께 검증한다.
 *
 * 나라장터는 정상 URL에서도 `fileType=`을 반환할 수 있으므로 이 값만 빈 문자열을 허용한다.
 */
@Component
class NaraBidNoticeAttachmentUrlPolicy {
    /** URL이 허용 계약을 만족하면 `null`, 그렇지 않으면 안전한 오류 설명을 반환한다. */
    fun validate(
        value: String,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): String? {
        if (value.length > MAX_URL_LENGTH) return "첨부파일 URL이 허용 길이를 초과합니다."
        val uri = runCatching { URI(value) }.getOrElse { return "첨부파일 URL 형식이 올바르지 않습니다." }
        if (uri.isOpaque) return "첨부파일 URL은 계층형 URI여야 합니다."
        if (!uri.scheme.equals(HTTPS, ignoreCase = true)) return "첨부파일 URL scheme은 https여야 합니다."
        if (!uri.host.equals(ALLOWED_HOST, ignoreCase = true)) return "첨부파일 URL host가 허용되지 않습니다."
        if (uri.port != -1 && uri.port != HTTPS_PORT) return "첨부파일 URL port가 허용되지 않습니다."
        if (uri.rawPath != ALLOWED_PATH) return "첨부파일 URL path가 허용되지 않습니다."
        if (uri.userInfo != null) return "첨부파일 URL에 userinfo를 사용할 수 없습니다."
        if (uri.fragment != null) return "첨부파일 URL에 fragment를 사용할 수 없습니다."

        val query = parseQuery(uri.rawQuery) ?: return "첨부파일 URL query가 올바르지 않습니다."
        if (query.keys.any { it !in ALLOWED_QUERY_KEYS }) return "첨부파일 URL에 허용되지 않은 query parameter가 있습니다."
        if (query[BID_NOTICE_NO] != bidNtceNo) return "첨부파일 URL 공고번호가 현재 item과 일치하지 않습니다."
        if (query[BID_NOTICE_ORDER] != bidNtceOrd) return "첨부파일 URL 공고차수가 현재 item과 일치하지 않습니다."
        val fileSeq = query[FILE_SEQUENCE]?.toLongOrNull()
        if (fileSeq == null || fileSeq <= 0L) return "첨부파일 URL fileSeq는 양의 정수여야 합니다."
        return null
    }

    /** 디코딩 후 중복 key까지 거부해 percent-encoding을 이용한 검증 우회를 막는다. */
    private fun parseQuery(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrBlank()) return null
        val result = linkedMapOf<String, String>()
        rawQuery.split('&').forEach { pair ->
            val separator = pair.indexOf('=')
            if (separator <= 0) return null
            val key = decode(pair.substring(0, separator)) ?: return null
            val value = decode(pair.substring(separator + 1)) ?: return null
            if (key.isBlank() || result.putIfAbsent(key, value) != null) return null
            if (value.isBlank() && key != FILE_TYPE) return null
        }
        return result
    }

    /** 한 번 디코딩한 결과에 다시 인코딩된 octet이 남으면 이중 디코딩 우회로 보고 거부한다. */
    private fun decode(value: String): String? {
        if (value.contains('+') || !hasValidPercentEncoding(value)) return null
        val decoded = runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8) }.getOrNull() ?: return null
        if (ENCODED_OCTET.containsMatchIn(decoded)) return null
        return decoded
    }

    private fun hasValidPercentEncoding(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            if (value[index] != '%') {
                index++
                continue
            }
            if (index + 2 >= value.length || !value[index + 1].isHexDigit() || !value[index + 2].isHexDigit()) return false
            index += 3
        }
        return true
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private companion object {
        private const val HTTPS = "https"
        private const val HTTPS_PORT = 443
        private const val ALLOWED_HOST = "www.g2b.go.kr"
        private const val ALLOWED_PATH = "/pn/pnp/pnpe/UntyAtchFile/downloadFile.do"
        private const val BID_NOTICE_NO = "bidPbancNo"
        private const val BID_NOTICE_ORDER = "bidPbancOrd"
        private const val FILE_SEQUENCE = "fileSeq"
        private const val FILE_TYPE = "fileType"
        private const val MAX_URL_LENGTH = 1000
        private val ENCODED_OCTET = Regex("%[0-9a-fA-F]{2}")
        private val ALLOWED_QUERY_KEYS = setOf(BID_NOTICE_NO, BID_NOTICE_ORDER, FILE_SEQUENCE, FILE_TYPE, "prcmBsneSeCd")
    }
}

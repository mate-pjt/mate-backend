package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** 나라장터 공고 URL 필드별 공식 path/query 계약과 현재 공고 식별값을 검증한다. */
@Component
class NaraBidNoticeDetailUrlPolicy {
    fun validate(
        value: String,
        source: Source,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): String? {
        if (value.length > MAX_URL_LENGTH) return "나라장터 공고 URL이 허용 길이를 초과합니다."
        val uri = runCatching { URI(value) }.getOrElse { return "나라장터 공고 URL 형식이 올바르지 않습니다." }
        if (uri.isOpaque) return "나라장터 공고 URL은 계층형 URI여야 합니다."
        if (!uri.scheme.equals(HTTPS, ignoreCase = true)) return "나라장터 공고 URL scheme은 https여야 합니다."
        if (!uri.host.equals(ALLOWED_HOST, ignoreCase = true)) return "나라장터 공고 URL host가 허용되지 않습니다."
        if (uri.port != -1 && uri.port != HTTPS_PORT) return "나라장터 공고 URL port가 허용되지 않습니다."
        if (uri.userInfo != null) return "나라장터 공고 URL에 userinfo를 사용할 수 없습니다."
        if (uri.fragment != null) return "나라장터 공고 URL에 fragment를 사용할 수 없습니다."

        val rule = source.rule
        if (uri.rawPath !in rule.allowedPaths) return "나라장터 공고 URL path가 허용되지 않습니다. field=${source.fieldName}"
        val query = parseQuery(uri.rawQuery) ?: return "나라장터 공고 URL query가 올바르지 않습니다."
        if (query.keys.any { it !in rule.allowedQueryKeys }) {
            return "나라장터 공고 URL에 허용되지 않은 query parameter가 있습니다."
        }
        if (query[BID_NOTICE_NO] != bidNtceNo) return "나라장터 공고 URL 공고번호가 현재 item과 일치하지 않습니다."
        if (query[BID_NOTICE_ORDER] != bidNtceOrd) return "나라장터 공고 URL 공고차수가 현재 item과 일치하지 않습니다."
        if (query[PROCUREMENT_BUSINESS_CODE]?.isBlank() == true) return "나라장터 공고 URL 조달업무구분이 비어 있습니다."
        if (query[PUBLIC_NOTICE_TYPE]?.let { it != PUBLIC_NOTICE } == true) return "나라장터 공고 URL 공고유형이 올바르지 않습니다."
        return null
    }

    /** 두 필드의 현재 공식 값이 같더라도 서로 다른 원천 계약으로 유지한다. */
    enum class Source(
        val fieldName: String,
        internal val rule: Rule,
    ) {
        DETAIL(
            fieldName = "bidNtceDtlUrl",
            rule =
                Rule(
                    allowedPaths = setOf("/link/PNPE027_01/single/"),
                    allowedQueryKeys = DETAIL_QUERY_KEYS,
                ),
        ),
        NOTICE(
            fieldName = "bidNtceUrl",
            rule =
                Rule(
                    allowedPaths = setOf("/link/PNPE027_01/single/"),
                    allowedQueryKeys = NOTICE_QUERY_KEYS,
                ),
        ),
    }

    internal data class Rule(
        val allowedPaths: Set<String>,
        val allowedQueryKeys: Set<String>,
    )

    /** 디코딩한 key의 중복과 이중 인코딩을 함께 거부한다. */
    private fun parseQuery(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrBlank()) return null
        val result = linkedMapOf<String, String>()
        rawQuery.split('&').forEach { pair ->
            val separator = pair.indexOf('=')
            if (separator <= 0) return null
            val key = decode(pair.substring(0, separator)) ?: return null
            val value = decode(pair.substring(separator + 1)) ?: return null
            if (key.isBlank() || value.isBlank() || result.putIfAbsent(key, value) != null) return null
        }
        return result
    }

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
        private const val BID_NOTICE_NO = "bidPbancNo"
        private const val BID_NOTICE_ORDER = "bidPbancOrd"
        private const val PROCUREMENT_BUSINESS_CODE = "prcmBsneSeCd"
        private const val PUBLIC_NOTICE_TYPE = "pbancType"
        private const val PUBLIC_NOTICE = "pbanc"
        private const val MAX_URL_LENGTH = 1000
        private val ENCODED_OCTET = Regex("%[0-9a-fA-F]{2}")

        // 공식 문서가 같은 예시 URL을 제공하더라도 필드별 allowlist를 독립적으로 변경할 수 있게 분리한다.
        private val DETAIL_QUERY_KEYS = setOf(BID_NOTICE_NO, BID_NOTICE_ORDER, PROCUREMENT_BUSINESS_CODE, PUBLIC_NOTICE_TYPE)
        private val NOTICE_QUERY_KEYS = setOf(BID_NOTICE_NO, BID_NOTICE_ORDER, PROCUREMENT_BUSINESS_CODE, PUBLIC_NOTICE_TYPE)
    }
}

package kr.co.mate.mate_api.application.service.bid.attachment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class NaraBidNoticeAttachmentUrlPolicyTest {
    private val policy = NaraBidNoticeAttachmentUrlPolicy()

    @Test
    @DisplayName("정확한 HTTPS host·path와 공고 식별 query는 허용한다")
    fun validate_validUrl_returnsNull() {
        val value = validUrl(extraQuery = "&fileType=&prcmBsneSeCd=01")

        assertThat(policy.validate(value, BID_NOTICE_NO, BID_NOTICE_ORDER)).isNull()
    }

    @Test
    @DisplayName("명시적인 기본 HTTPS port와 percent-encoded 공고 식별값은 허용한다")
    fun validate_defaultPortAndEncodedValues_returnsNull() {
        val value =
            "https://WWW.G2B.GO.KR:443$PATH" +
                "?bidPbancNo=2026%2D000001&bidPbancOrd=0%30&fileSeq=7"

        assertThat(policy.validate(value, BID_NOTICE_NO, BID_NOTICE_ORDER)).isNull()
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("invalidUrls")
    @DisplayName("SSRF와 query 검증 우회 URL을 거부한다")
    fun validate_invalidUrl_returnsSafeReason(
        value: String,
        expectedReason: String,
    ) {
        val result = policy.validate(value, BID_NOTICE_NO, BID_NOTICE_ORDER)

        assertThat(result).contains(expectedReason)
        assertThat(result).doesNotContain(value)
    }

    @Test
    @DisplayName("URL 길이 1000자는 허용하고 1001자는 거부한다")
    fun validate_urlLengthBoundary_enforcesMaximum() {
        val prefix = validUrl(extraQuery = "&prcmBsneSeCd=")
        val atMaximum = prefix + "a".repeat(1000 - prefix.length)
        val overMaximum = atMaximum + "b"

        assertThat(atMaximum).hasSize(1000)
        assertThat(overMaximum).hasSize(1001)
        assertThat(policy.validate(atMaximum, BID_NOTICE_NO, BID_NOTICE_ORDER)).isNull()
        assertThat(policy.validate(overMaximum, BID_NOTICE_NO, BID_NOTICE_ORDER)).contains("허용 길이")
    }

    companion object {
        private const val BID_NOTICE_NO = "2026-000001"
        private const val BID_NOTICE_ORDER = "00"
        private const val PATH = "/pn/pnp/pnpe/UntyAtchFile/downloadFile.do"

        private fun validUrl(extraQuery: String = ""): String =
            "https://www.g2b.go.kr$PATH" +
                "?bidPbancNo=$BID_NOTICE_NO&bidPbancOrd=$BID_NOTICE_ORDER&fileSeq=7$extraQuery"

        @JvmStatic
        fun invalidUrls(): List<Arguments> =
            listOf(
                Arguments.of(validUrl().replace("https://", "http://"), "scheme"),
                Arguments.of(validUrl().replace("www.g2b.go.kr", "evil.example"), "host"),
                Arguments.of(validUrl().replace("www.g2b.go.kr", "www.g2b.go.kr.evil.example"), "host"),
                Arguments.of(validUrl().replace("www.g2b.go.kr", "www.g2b.go.kr:8443"), "port"),
                Arguments.of(validUrl().replace(PATH, "$PATH/extra"), "path"),
                Arguments.of(validUrl().replace("https://", "https://user@"), "userinfo"),
                Arguments.of(validUrl() + "#fragment", "fragment"),
                Arguments.of(validUrl(extraQuery = "&redirect=https://evil.example"), "허용되지 않은"),
                Arguments.of(validUrl().replace(BID_NOTICE_NO, "OTHER"), "공고번호"),
                Arguments.of(validUrl().replace("bidPbancOrd=00", "bidPbancOrd=01"), "공고차수"),
                Arguments.of(validUrl().replace("fileSeq=7", "fileSeq=0"), "양의 정수"),
                Arguments.of(validUrl().replace("fileSeq=7", "fileSeq=-1"), "양의 정수"),
                Arguments.of(validUrl().replace("fileSeq=7", "fileSeq=9223372036854775808"), "양의 정수"),
                Arguments.of(validUrl(extraQuery = "&fileSeq=8"), "query"),
                Arguments.of(validUrl(extraQuery = "&%62idPbancNo=$BID_NOTICE_NO"), "query"),
                Arguments.of(validUrl().replace("bidPbancNo", "bidPbanc%254Eo"), "query"),
                Arguments.of(validUrl().replace(BID_NOTICE_NO, "2026+000001"), "query"),
                Arguments.of(validUrl().replace("fileSeq=7", "fileSeq"), "query"),
                Arguments.of(validUrl().replace("fileSeq=7", "fileSeq="), "query"),
            )
    }
}

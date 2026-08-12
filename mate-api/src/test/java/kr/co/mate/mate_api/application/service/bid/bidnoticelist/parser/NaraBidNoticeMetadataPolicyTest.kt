package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidNoticeMetadataPolicyTest {
    private val policy = NaraBidNoticeDetailUrlPolicy()
    private val normalizer = NaraBidNoticeListMetadataNormalizer(policy)
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `공식 https URL과 현재 공고 identity를 허용한다`() {
        assertThat(policy.validate(validUrl(), NaraBidNoticeDetailUrlPolicy.Source.DETAIL, NOTICE_NO, ORDER)).isNull()
    }

    @Test
    fun `scheme host port userinfo fragment path 경계를 거부한다`() {
        val invalidUrls =
            listOf(
                validUrl().replace("https://", "http://"),
                validUrl().replace("www.g2b.go.kr", "evil.g2b.go.kr"),
                validUrl().replace("www.g2b.go.kr", "www.g2b.go.kr:444"),
                validUrl().replace("https://", "https://user@"),
                validUrl() + "#fragment",
                validUrl().replace("/link/PNPE027_01/single/", "/other/"),
            )

        invalidUrls.forEach {
            assertThat(policy.validate(it, NaraBidNoticeDetailUrlPolicy.Source.DETAIL, NOTICE_NO, ORDER)).isNotNull()
        }
    }

    @Test
    fun `중복 key 잘못된 percent plus 이중 encoding을 거부한다`() {
        val suffixes =
            listOf(
                "&bidPbancNo=$NOTICE_NO",
                "&extra=%",
                "&extra=a+b",
                "&extra=%252F",
            )
        suffixes.forEach {
            assertThat(policy.validate(validUrl() + it, NaraBidNoticeDetailUrlPolicy.Source.DETAIL, NOTICE_NO, ORDER)).isNotNull()
        }
    }

    @Test
    fun `URL의 공고번호와 차수가 현재 item과 다르면 거부한다`() {
        assertThat(policy.validate(validUrl(), NaraBidNoticeDetailUrlPolicy.Source.DETAIL, "OTHER", ORDER)).isNotNull()
        assertThat(policy.validate(validUrl(), NaraBidNoticeDetailUrlPolicy.Source.DETAIL, NOTICE_NO, "999")).isNotNull()
    }

    @Test
    fun `담당자 값은 trim하고 빈 값은 null로 정규화한다`() {
        val result =
            normalizer.normalize(
                mapper.readTree(
                    """{"ntceInsttOfclNm":"  담당자  ","ntceInsttOfclTelNo":"   ","bidNtceDtlUrl":"${validUrl()}"}""",
                ),
                NOTICE_NO,
                ORDER,
            ) as NaraBidNoticeListMetadataNormalizer.Result.Success

        assertThat(result.noticeAgencyOfficerName).isEqualTo("담당자")
        assertThat(result.noticeAgencyOfficerPhone).isNull()
        assertThat(result.noticeUrl).isEqualTo(validUrl())
    }

    @Test
    fun `담당자 필드는 정확한 최대 길이만 허용하고 제어문자를 거부한다`() {
        val accepted = normalizer.normalize(mapper.readTree("""{"ntceInsttOfclNm":"${"가".repeat(35)}"}"""), NOTICE_NO, ORDER)
        val tooLong = normalizer.normalize(mapper.readTree("""{"ntceInsttOfclNm":"${"가".repeat(36)}"}"""), NOTICE_NO, ORDER)
        val control = normalizer.normalize(mapper.readTree("""{"ntceInsttOfclNm":"담당\n자"}"""), NOTICE_NO, ORDER)

        assertThat(accepted).isInstanceOf(NaraBidNoticeListMetadataNormalizer.Result.Success::class.java)
        assertThat(tooLong).isInstanceOf(NaraBidNoticeListMetadataNormalizer.Result.Failure::class.java)
        assertThat(control).isInstanceOf(NaraBidNoticeListMetadataNormalizer.Result.Failure::class.java)
    }

    @Test
    fun `상세 URL이 있으면 우선하며 잘못된 상세 URL을 일반 URL로 숨기지 않는다`() {
        val result =
            normalizer.normalize(
                mapper.readTree("""{"bidNtceDtlUrl":"http://invalid","bidNtceUrl":"${validUrl()}"}"""),
                NOTICE_NO,
                ORDER,
            )

        assertThat(result).isInstanceOf(NaraBidNoticeListMetadataNormalizer.Result.Failure::class.java)
        assertThat((result as NaraBidNoticeListMetadataNormalizer.Result.Failure).field).isEqualTo("bidNtceDtlUrl")
    }

    @Test
    fun `상세 URL이 없으면 일반 URL로 fallback하고 둘 다 없으면 null이다`() {
        val fallback =
            normalizer.normalize(mapper.readTree("""{"bidNtceUrl":"${validUrl()}"}"""), NOTICE_NO, ORDER)
                as NaraBidNoticeListMetadataNormalizer.Result.Success
        val missing =
            normalizer.normalize(mapper.readTree("{}"), NOTICE_NO, ORDER)
                as NaraBidNoticeListMetadataNormalizer.Result.Success

        assertThat(fallback.noticeUrl).isEqualTo(validUrl())
        assertThat(missing.noticeUrl).isNull()
    }

    private fun validUrl() =
        "https://www.g2b.go.kr/link/PNPE027_01/single/?bidPbancNo=$NOTICE_NO&bidPbancOrd=$ORDER&prcmBsneSeCd=01&pbancType=pbanc"

    private companion object {
        const val NOTICE_NO = "R26BK00000001"
        const val ORDER = "000"
    }
}

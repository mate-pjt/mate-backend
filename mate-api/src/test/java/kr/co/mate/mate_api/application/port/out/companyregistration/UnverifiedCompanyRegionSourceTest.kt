package kr.co.mate.mate_api.application.port.out.companyregistration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class UnverifiedCompanyRegionSourceTest {
    @Test
    fun `로그 문자열에는 주소를 숨기고 관찰 시각만 남긴다`() {
        val observedAt = OffsetDateTime.parse("2026-08-26T12:34:56+09:00")
        val source = UnverifiedCompanyRegionSource("서울특별시 비공개로 1", observedAt)

        assertThat(source.toString())
            .isEqualTo("UnverifiedCompanyRegionSource(observedAt=$observedAt, values=[REDACTED])")
            .doesNotContain(source.baseAddress)
    }
}

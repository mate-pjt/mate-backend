package kr.co.mate.mate_api.domain.companyprofile.query

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PublicProcurementPerformanceQueryPolicyTest {
    @Test
    fun `기본과 partial 연도 입력을 inclusive 범위로 확정한다`() {
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(null, null, 2026))
            .isEqualTo(PublicProcurementPerformanceYearRange(2021, 2026))
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(2023, null, 2026))
            .isEqualTo(PublicProcurementPerformanceYearRange(2023, 2026))
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(null, 2020, 2026))
            .isEqualTo(PublicProcurementPerformanceYearRange(2015, 2020))
    }

    @Test
    fun `역전 미래 10년 초과 범위를 거부한다`() {
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(2026, 2025, 2026)).isNull()
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(2020, 2027, 2026)).isNull()
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(2016, 2026, 2026)).isNull()
        assertThat(PublicProcurementPerformanceQueryPolicy.resolve(2017, 2026, 2026))
            .isEqualTo(PublicProcurementPerformanceYearRange(2017, 2026))
    }
}

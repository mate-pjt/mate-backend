package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nara.statistics.PublicProcurementStatisticsHttpAdapter
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

class TestFixturePublicProcurementStatisticsAdapterTest {
    private val delegate = mock(PublicProcurementStatisticsHttpAdapter::class.java)
    private val adapter = TestFixturePublicProcurementStatisticsAdapter(delegate, CLOCK)

    @Test
    fun `공사실적이 있는 시나리오는 전체 연계시스템 합계를 돌려준다`() {
        val result = adapter.findConstructionPerformance(query("0000000015")) as PublicProcurementPerformanceResult.Found

        assertThat(result.value.linkSystemName).isEqualTo("전체")
        assertThat(result.value.constructionContractCount).isEqualTo(BigInteger.valueOf(12))
        assertThat(result.value.constructionContractAmount).isEqualTo(BigInteger.valueOf(3_450_000_000))
        verifyNoInteractions(delegate)
    }

    @Test
    fun `공사실적이 없는 시나리오는 자료 없음으로 돌려준다`() {
        assertThat(adapter.findConstructionPerformance(query("0000000029")))
            .isInstanceOf(PublicProcurementPerformanceResult.NoData::class.java)
    }

    @Test
    fun `테스트 번호가 아니면 실제 공공조달 통계 adapter에 그대로 맡긴다`() {
        val query = query("1234567891")
        val real = PublicProcurementPerformanceResult.NoData(OffsetDateTime.now(CLOCK))
        `when`(delegate.findConstructionPerformance(query)).thenReturn(real)

        assertThat(adapter.findConstructionPerformance(query)).isSameAs(real)
    }

    private fun query(businessNumber: String) =
        PublicProcurementPerformanceQuery(
            CompanyProfileEnrichmentTargetBusinessNumber(businessNumber),
            YearMonth.of(2025, 1),
            YearMonth.of(2025, 12),
        )

    private companion object {
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-20T01:00:00Z"), ZoneOffset.UTC)
    }
}

package kr.co.mate.mate_api.domain.companyprofile.projection

import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class CompanyCapabilitySummaryPolicyTest {
    @Test
    fun `대표가 둘 이상이면 대표 중 가장 큰 금액과 그 연도를 고른다`() {
        val result = summarize(entry(900, false), entry(300, true, 2024), entry(500, true, 2025), unlisted = listOf(700))

        assertSummary(result, 500, 2025, SignupCompanyEvidenceStatus.YES)
    }

    @Test
    fun `실적이 되지 못한 대표에 금액이 있으면 그 금액을 쓴다`() {
        val result = summarize(entry(900, false, 2025), unlisted = listOf(null, 700))

        assertSummary(result, 700, null, SignupCompanyEvidenceStatus.YES)
    }

    @Test
    fun `실적이 되지 못한 대표에 금액이 없으면 가장 큰 실적 금액에 대표면허 보유로 표시한다`() {
        val result = summarize(entry(300, false), entry(900, false, 2025), unlisted = listOf(null))

        assertSummary(result, 900, 2025, SignupCompanyEvidenceStatus.YES)
    }

    @Test
    fun `대표가 없으면 가장 큰 금액을 쓰고 모두 확인됐을 때만 미보유다`() {
        assertSummary(summarize(entry(300, false), entry(900, false)), 900, null, SignupCompanyEvidenceStatus.NO)
        assertSummary(summarize(entry(300, false), entry(900, null)), 900, null, SignupCompanyEvidenceStatus.UNKNOWN)
        assertSummary(summarize(), null, null, SignupCompanyEvidenceStatus.UNKNOWN)
    }

    private fun summarize(
        vararg entries: CompanyCapabilitySummaryCandidate,
        unlisted: List<Long?> = emptyList(),
    ) = CompanyCapabilitySummaryPolicy.summarize(
        entries.toList(),
        unlisted.map { CompanyUnlistedRepresentative(it?.let(BigDecimal::valueOf)) },
    )

    private fun entry(
        amount: Long,
        representative: Boolean?,
        year: Int? = null,
    ) = CompanyCapabilitySummaryCandidate(BigDecimal.valueOf(amount), year, representative)

    private fun assertSummary(
        actual: CompanyCapabilitySummary,
        amount: Long?,
        year: Int?,
        status: SignupCompanyEvidenceStatus,
    ) {
        assertThat(actual).isEqualTo(CompanyCapabilitySummary(amount?.let(BigDecimal::valueOf), year, status))
    }
}

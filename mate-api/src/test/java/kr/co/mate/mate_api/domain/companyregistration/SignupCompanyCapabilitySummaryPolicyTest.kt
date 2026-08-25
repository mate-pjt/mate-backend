package kr.co.mate.mate_api.domain.companyregistration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class SignupCompanyCapabilitySummaryPolicyTest {
    @Test
    fun `대표면허 금액을 우선하고 같은 그룹은 금액 내림차순과 원본 행 순서로 결정한다`() {
        val result =
            SignupCompanyCapabilitySummaryPolicy.summarize(
                listOf(
                    candidate(1, "900", false),
                    candidate(4, "300", true),
                    candidate(2, "300", true),
                    candidate(3, "700", null),
                ),
            )

        assertThat(result.amountKrw).isEqualByComparingTo("300")
        assertThat(result.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.YES)
    }

    @Test
    fun `대표면허 행이 없으면 가장 큰 금액을 선택한다`() {
        val result =
            SignupCompanyCapabilitySummaryPolicy.summarize(
                listOf(candidate(1, "100", false), candidate(2, "500", null)),
            )

        assertThat(result.amountKrw).isEqualByComparingTo("500")
    }

    @Test
    fun `대표면허 상태는 금액 선택과 분리해 YES NO UNKNOWN을 집계한다`() {
        val yes = SignupCompanyCapabilitySummaryPolicy.summarize(listOf(candidate(1, null, false), candidate(2, null, true)))
        val no = SignupCompanyCapabilitySummaryPolicy.summarize(listOf(candidate(1, null, false), candidate(2, null, false)))
        val unknown =
            SignupCompanyCapabilitySummaryPolicy.summarize(listOf(candidate(1, null, false), candidate(2, null, null)))

        assertThat(yes.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.YES)
        assertThat(no.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.NO)
        assertThat(unknown.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.UNKNOWN)
    }

    private fun candidate(
        row: Int,
        amount: String?,
        representative: Boolean?,
    ) = SignupCompanyCapabilityCandidate(row, amount?.let(::BigDecimal), representative)
}

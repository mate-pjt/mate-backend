package kr.co.mate.mate_api.domain.company

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyAddressRegionSelectionPolicyTest {
    private val policy = CompanyAddressRegionSelectionPolicy()

    @Test
    fun `주소 공백을 정리하고 가장 깊은 단일 지역을 선택한다`() {
        val normalized = policy.normalizeAddress("  충청남도   금산군 금산읍  ")
        val selected =
            policy.select(
                listOf(
                    CompanyAddressRegionCandidate(44L, 1, "충청남도"),
                    CompanyAddressRegionCandidate(44710L, 2, "충청남도 금산군"),
                ),
            )

        assertThat(normalized).isEqualTo("충청남도 금산군 금산읍")
        assertThat(selected).isEqualTo(44710L)
    }

    @Test
    fun `같은 우선순위에 서로 다른 지역이 남으면 추측하지 않는다`() {
        val selected =
            policy.select(
                listOf(
                    CompanyAddressRegionCandidate(11140L, 2, "중구"),
                    CompanyAddressRegionCandidate(26110L, 2, "중구"),
                ),
            )

        assertThat(selected).isNull()
        assertThat(policy.normalizeAddress("   ")).isNull()
    }
}

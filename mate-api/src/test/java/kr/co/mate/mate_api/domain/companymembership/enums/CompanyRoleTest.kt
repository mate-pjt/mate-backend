package kr.co.mate.mate_api.domain.companymembership.enums

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CompanyRoleTest {
    @Test
    @DisplayName("회사 역할 포함 관계의 전체 행렬을 판정한다")
    fun includes_allRolePairs_matchesPolicyMatrix() {
        val included =
            setOf(
                CompanyRole.ADMIN to CompanyRole.ADMIN,
                CompanyRole.ADMIN to CompanyRole.AGENT,
                CompanyRole.ADMIN to CompanyRole.VIEWER,
                CompanyRole.AGENT to CompanyRole.AGENT,
                CompanyRole.AGENT to CompanyRole.VIEWER,
                CompanyRole.VIEWER to CompanyRole.VIEWER,
            )

        CompanyRole.entries.forEach { current ->
            CompanyRole.entries.forEach { required ->
                assertThat(current.includes(required))
                    .describedAs("current=%s, required=%s", current, required)
                    .isEqualTo(current to required in included)
            }
        }
    }
}

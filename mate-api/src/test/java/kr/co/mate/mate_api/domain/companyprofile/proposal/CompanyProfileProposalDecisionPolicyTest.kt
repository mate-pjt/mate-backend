package kr.co.mate.mate_api.domain.companyprofile.proposal

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

class CompanyProfileProposalDecisionPolicyTest {
    @Test
    fun `membership ADD 후 같은 target SELECTED는 유효하다`() {
        val changes =
            listOf(
                membership(CompanyProfileChangeAction.ADD, 20L),
                representative(CompanyIndustryRepresentativeStatus.SELECTED, 20L),
            )

        assertThat(CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(state(setOf(10L)), changes)).isTrue()
    }

    @Test
    fun `membership ADD 없이 inactive target SELECTED는 거부한다`() {
        assertThat(
            CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(
                state(setOf(10L)),
                listOf(representative(CompanyIndustryRepresentativeStatus.SELECTED, 20L)),
            ),
        ).isFalse()
    }

    @Test
    fun `selected membership REMOVE에는 같은 batch 대표 변경이 필요하다`() {
        val current = state(setOf(10L, 20L), CompanyIndustryRepresentativeStatus.SELECTED, 10L)

        assertThat(
            CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(
                current,
                listOf(membership(CompanyProfileChangeAction.REMOVE, 10L)),
            ),
        ).isFalse()
        assertThat(
            CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(
                current,
                listOf(
                    membership(CompanyProfileChangeAction.REMOVE, 10L),
                    representative(CompanyIndustryRepresentativeStatus.SELECTED, 20L),
                ),
            ),
        ).isTrue()
    }

    @Test
    fun `대표 변경 두 건은 현재값 fallback 없이 거부한다`() {
        val changes =
            listOf(
                representative(CompanyIndustryRepresentativeStatus.NONE, null),
                representative(CompanyIndustryRepresentativeStatus.SELECTED, 10L),
            )

        assertThat(CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(state(setOf(10L)), changes)).isFalse()
    }

    private fun state(
        active: Set<Long>,
        status: CompanyIndustryRepresentativeStatus = CompanyIndustryRepresentativeStatus.NONE,
        selected: Long? = null,
    ) = CompanyProfileIndustryDecisionState(active, status, selected)

    private fun membership(
        action: CompanyProfileChangeAction,
        industryId: Long,
    ) = CompanyProfileIndustryAcceptedChange.Membership(UUID.randomUUID(), action, industryId)

    private fun representative(
        status: CompanyIndustryRepresentativeStatus,
        industryId: Long?,
    ) = CompanyProfileIndustryAcceptedChange.Representative(UUID.randomUUID(), status, industryId)
}

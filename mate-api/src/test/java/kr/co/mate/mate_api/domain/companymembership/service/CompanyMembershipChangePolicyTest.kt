package kr.co.mate.mate_api.domain.companymembership.service

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyMembershipChangePolicyTest {
    private val policy = CompanyMembershipChangePolicy()

    @Test
    fun `admin can directly edit lower rank within grant subset`() {
        val decision = policy.classifyPermissionChange(admin(), viewer(), CompanyPositionType.CUSTOM, agent())

        assertThat(decision).isEqualTo(CompanyMembershipChangeDecision.DIRECT)
    }

    @Test
    fun `same rank and representative changes require target approval`() {
        assertThat(policy.classifyPositionChange(agent(), agent(), CompanyPositionType.CUSTOM))
            .isEqualTo(CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED)
        assertThat(policy.classifyPositionChange(admin(), viewer(), CompanyPositionType.REPRESENTATIVE))
            .isEqualTo(CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED)
    }

    @Test
    fun `delegated non-admin cannot initiate representative structural changes`() {
        val delegatedAgent =
            kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet.of(
                agent().toSet() +
                    setOf(
                        CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE,
                        CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT,
                    ),
            )

        assertThat(
            policy.classifyPermissionChange(
                delegatedAgent,
                admin(),
                CompanyPositionType.REPRESENTATIVE,
                viewer(),
            ),
        ).isEqualTo(CompanyMembershipChangeDecision.FORBIDDEN)
        assertThat(policy.classifyPositionChange(delegatedAgent, admin(), CompanyPositionType.REPRESENTATIVE))
            .isEqualTo(CompanyMembershipChangeDecision.FORBIDDEN)
    }

    @Test
    fun `grant beyond actor and admin promotion cannot be directly applied`() {
        assertThat(policy.classifyPermissionChange(agent(), viewer(), CompanyPositionType.CUSTOM, admin()))
            .isEqualTo(CompanyMembershipChangeDecision.FORBIDDEN)
        assertThat(policy.classifyPermissionChange(admin(), viewer(), CompanyPositionType.CUSTOM, admin()))
            .isEqualTo(CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED)
    }

    @Test
    fun `new membership grant must stay inside actor leaves and admin requires full admin actor`() {
        assertThat(policy.classifyNewMembershipGrant(agent(), viewer()))
            .isEqualTo(CompanyMembershipChangeDecision.DIRECT)
        assertThat(policy.classifyNewMembershipGrant(agent(), admin()))
            .isEqualTo(CompanyMembershipChangeDecision.FORBIDDEN)
        assertThat(policy.classifyNewMembershipGrant(admin(), admin()))
            .isEqualTo(CompanyMembershipChangeDecision.DIRECT)
    }

    @Test
    fun `self-demotion permits deletion but forbids adding a leaf absent from current permissions`() {
        assertThat(policy.classifySelfDemotion(agent(), viewer()))
            .isEqualTo(CompanyMembershipChangeDecision.DIRECT)
        val added =
            kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet.of(
                agent().toSet() + CompanyPermission.COMPANY_POSITION_MANAGE,
            )
        assertThat(policy.classifySelfDemotion(agent(), added))
            .isEqualTo(CompanyMembershipChangeDecision.FORBIDDEN)
    }

    private fun viewer() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)

    private fun agent() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT)

    private fun admin() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
}

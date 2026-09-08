package kr.co.mate.mate_api.domain.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CompanyMembershipChangeRequestPolicyTest {
    private val policy = CompanyMembershipChangeRequestPolicy()
    private val admin = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
    private val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
    private val regular = CompanyMembershipChangePositionSnapshot(1, 1, CompanyPositionType.CUSTOM, "사원")
    private val representative = CompanyMembershipChangePositionSnapshot(2, 1, CompanyPositionType.REPRESENTATIVE, "대표자")

    @Test
    fun `representative appointment proposes full admin while permissions-only reduction stays forbidden`() {
        assertThat(
            policy.proposedPermissions(CompanyMembershipChangeKind.POSITION, viewer, CompanyPositionType.REPRESENTATIVE, null),
        ).isEqualTo(admin)
        assertThat(
            assertThrows<MateException> {
                policy.proposedPermissions(CompanyMembershipChangeKind.PERMISSIONS, admin, CompanyPositionType.REPRESENTATIVE, viewer)
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.REPRESENTATIVE_PERMISSION_CONFLICT)
    }

    @Test
    fun `action permission is required even for unchanged target snapshot`() {
        val before = CompanyMembershipChangePermissionSnapshot.capture(viewer)
        val proposal = CompanyMembershipChangeProposal(CompanyMembershipChangeKind.POSITION, regular, before, regular, before, before)
        assertThat(policy.isUnchanged(proposal)).isTrue()
        assertThat(policy.classify(viewer, proposal)).isEqualTo(CompanyMembershipChangeDecision.FORBIDDEN)
        assertThat(policy.classify(admin, proposal)).isEqualTo(CompanyMembershipChangeDecision.DIRECT)
    }

    @Test
    fun `representative title removal with admin retained does not remove last admin`() {
        val full = CompanyMembershipChangePermissionSnapshot.capture(admin)
        val proposal = CompanyMembershipChangeProposal(CompanyMembershipChangeKind.POSITION, representative, full, regular, full, full)
        assertThat(policy.removesLastAdmin(proposal, 1)).isFalse()
        val remove = CompanyMembershipChangeProposal(CompanyMembershipChangeKind.REMOVE, representative, full, null, null, full)
        assertThat(policy.removesLastAdmin(remove, 1)).isTrue()
        assertThat(policy.removesLastAdmin(remove, 2)).isFalse()
    }
}

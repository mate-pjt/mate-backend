package kr.co.mate.mate_api.domain.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CompanyMembershipChangeProposalTest {
    private val position = CompanyMembershipChangePositionSnapshot(1, 1, CompanyPositionType.CUSTOM, "직원")
    private val representative = CompanyMembershipChangePositionSnapshot(2, 1, CompanyPositionType.REPRESENTATIVE, "대표자")
    private val agent =
        CompanyMembershipChangePermissionSnapshot.capture(
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT),
        )
    private val admin =
        CompanyMembershipChangePermissionSnapshot.capture(
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
        )

    @Test
    fun `position preserves permissions except representative appointment carries full admin`() {
        assertThrows<MateException> {
            CompanyMembershipChangeProposal(CompanyMembershipChangeKind.POSITION, position, agent, position, admin, admin)
        }
        CompanyMembershipChangeProposal(
            CompanyMembershipChangeKind.POSITION,
            position,
            agent,
            representative,
            admin,
            admin,
        ).validateForCreation()
    }

    @Test
    fun `new representative requires current admin but old snapshot remains readable`() {
        val old = CompanyMembershipChangeProposal(CompanyMembershipChangeKind.POSITION, position, agent, representative, agent, admin)
        assertThat(old.proposedPosition).isEqualTo(representative)
        assertThrows<MateException> { old.validateForCreation() }
    }

    @Test
    fun `remove has no proposed state and permissions kind cannot silently change position`() {
        assertThrows<MateException> {
            CompanyMembershipChangeProposal(
                CompanyMembershipChangeKind.REMOVE,
                position,
                agent,
                position,
                agent,
                admin,
            )
        }
        assertThrows<MateException> {
            CompanyMembershipChangeProposal(CompanyMembershipChangeKind.PERMISSIONS, position, agent, representative, admin, admin)
        }
        assertThrows<MateException> {
            CompanyMembershipChangeProposal(CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS, position, agent, null, agent, admin)
        }
    }

    @Test
    fun `restoring old or incomplete codes does not grant them current validity and copies input`() {
        val codes = mutableListOf("RETIRED_PERMISSION")
        val snapshot = CompanyMembershipChangePermissionSnapshot.restore(codes)
        codes.clear()
        assertThat(snapshot.toCodes()).containsExactly("RETIRED_PERMISSION")
        assertThrows<MateException> { snapshot.toCurrentPermissions() }
        assertThrows<MateException> { CompanyMembershipChangePermissionSnapshot.restore(emptyList()).toCurrentPermissions() }
    }
}

package kr.co.mate.mate_api.domain.companymembership.service

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CompanyRoleResolverTest {
    private val resolver = CompanyRoleResolver()

    @Test
    @DisplayName("모든 leaf를 가진 집합만 ADMIN으로 계산한다")
    fun resolve_allPermissions_returnsAdmin() {
        val permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)

        assertThat(resolver.resolve(permissions)).isEqualTo(CompanyRole.ADMIN)
    }

    @Test
    @DisplayName("AGENT 최소 집합과 추가 권한이 있으면 AGENT로 계산한다")
    fun resolve_agentMinimumWithExtraPermission_returnsAgent() {
        val permissions =
            CompanyPermissionSet.of(
                CompanyPermissionPresetRegistry.agentPermissions + CompanyPermission.COMPANY_MEMBER_INVITE,
            )

        assertThat(resolver.resolve(permissions)).isEqualTo(CompanyRole.AGENT)
    }

    @Test
    @DisplayName("AGENT 최소 집합에 미치지 않는 유효한 추가 권한 집합은 VIEWER로 계산한다")
    fun resolve_viewerWithExtraPermission_returnsViewer() {
        val permissions =
            CompanyPermissionSet.of(
                CompanyPermissionPresetRegistry.viewerPermissions + CompanyPermission.COMPANY_MEMBER_INVITE,
            )

        assertThat(resolver.resolve(permissions)).isEqualTo(CompanyRole.VIEWER)
    }
}

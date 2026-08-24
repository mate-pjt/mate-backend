package kr.co.mate.mate_api.domain.companymembership.enums

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CompanyPermissionTest {
    @Test
    @DisplayName("권한 registry는 합의한 세 category와 15개 leaf를 중복 없이 제공한다")
    fun registry_containsApprovedCategoriesAndLeaves() {
        assertThat(CompanyPermissionCategory.entries).hasSize(3)
        assertThat(CompanyPermission.entries).hasSize(15)
        assertThat(CompanyPermission.entries.map(CompanyPermission::name)).doesNotHaveDuplicates()
        assertThat(CompanyPermission.entries.groupBy(CompanyPermission::category).keys)
            .containsExactlyInAnyOrderElementsOf(CompanyPermissionCategory.entries)
    }

    @Test
    @DisplayName("category와 leaf의 표시 순서는 각 목록 안에서 중복되지 않는다")
    fun registry_displayOrdersAreStableWithinOwners() {
        assertThat(CompanyPermissionCategory.entries.map(CompanyPermissionCategory::displayOrder))
            .doesNotHaveDuplicates()
        CompanyPermission.entries.groupBy(CompanyPermission::category).forEach { (_, permissions) ->
            assertThat(permissions.map(CompanyPermission::displayOrder)).doesNotHaveDuplicates()
        }
        assertThat(CompanyPermission.entries)
            .allSatisfy { permission ->
                assertThat(permission.displayName).isNotBlank()
                assertThat(permission.description).isNotBlank()
            }
    }
}

package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionCategory
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyPermissionDefinitionServiceTest {
    private val service = CompanyPermissionDefinitionService()

    @Test
    fun `v1 catalog는 category와 leaf를 표시 순서로 한 번씩 반환한다`() {
        val result = service.get()

        assertThat(result.catalogVersion).isEqualTo("v1")
        assertThat(result.categories.map { it.code }).containsExactly(
            CompanyPermissionCategory.COMPANY_INFORMATION.name,
            CompanyPermissionCategory.MEMBER_MANAGEMENT.name,
            CompanyPermissionCategory.COMPANY_VERIFICATION_AND_MERGE.name,
        )
        assertThat(result.categories.flatMap { it.permissions }.map { it.code })
            .containsExactlyElementsOf(
                CompanyPermissionCategory.entries
                    .sortedBy { it.displayOrder }
                    .flatMap { category ->
                        CompanyPermission.entries
                            .filter { it.category == category }
                            .sortedWith(compareBy(CompanyPermission::displayOrder, CompanyPermission::name))
                            .map { it.name }
                    },
            ).doesNotHaveDuplicates()
    }

    @Test
    fun `preset은 VIEWER AGENT ADMIN 순서이며 ADMIN은 v1 전체 leaf를 포함한다`() {
        val result = service.get()

        assertThat(result.presets.map { it.role }).containsExactly(
            CompanyPermissionPreset.VIEWER,
            CompanyPermissionPreset.AGENT,
            CompanyPermissionPreset.ADMIN,
        )
        assertThat(result.presets.last().permissionCodes)
            .containsExactlyElementsOf(CompanyPermission.entries.map { it.name }.sorted())
        assertThat(result.presets[1].permissionCodes).containsAll(result.presets[0].permissionCodes)
    }

    @Test
    fun `catalogVersion v1은 현재 registry 의미와 response shape의 계약 버전이다`() {
        assertThat(CompanyPermissionDefinitionService.CATALOG_VERSION).isEqualTo("v1")
    }
}

package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionCategoryDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionDefinitionItemResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionPresetDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPermissionDefinitionsUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionCategory
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.springframework.stereotype.Service

/** 회사 소속 여부와 무관한 bounded permission registry를 화면 계약으로 투영한다. */
@Service
class CompanyPermissionDefinitionService : GetCompanyPermissionDefinitionsUseCase {
    override fun get(): CompanyPermissionDefinitionResult =
        CompanyPermissionDefinitionResult(
            catalogVersion = CATALOG_VERSION,
            categories =
                CompanyPermissionCategory.entries
                    .sortedBy { it.displayOrder }
                    .map { category -> category.toResult() },
            presets =
                PRESET_ORDER.map { preset ->
                    CompanyPermissionPresetDefinitionResult(
                        role = preset,
                        permissionCodes =
                            CompanyPermissionPresetRegistry
                                .permissionsFor(preset)
                                .toSet()
                                .sortedBy { it.name }
                                .map { it.name },
                    )
                },
        )

    private fun CompanyPermissionCategory.toResult(): CompanyPermissionCategoryDefinitionResult =
        CompanyPermissionCategoryDefinitionResult(
            code = name,
            name = displayName,
            permissions =
                CompanyPermission.entries
                    .filter { it.category == this }
                    .sortedWith(compareBy(CompanyPermission::displayOrder, CompanyPermission::name))
                    .map { permission ->
                        CompanyPermissionDefinitionItemResult(
                            code = permission.name,
                            name = permission.displayName,
                            description = permission.description,
                        )
                    },
        )

    companion object {
        /** Registry leaf 의미나 응답 shape가 바뀔 때 함께 올리는 공개 catalog 계약 버전이다. */
        const val CATALOG_VERSION = "v1"

        private val PRESET_ORDER =
            listOf(
                CompanyPermissionPreset.VIEWER,
                CompanyPermissionPreset.AGENT,
                CompanyPermissionPreset.ADMIN,
            )
    }
}

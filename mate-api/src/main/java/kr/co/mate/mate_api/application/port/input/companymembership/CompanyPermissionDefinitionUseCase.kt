package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset

fun interface GetCompanyPermissionDefinitionsUseCase {
    fun get(): CompanyPermissionDefinitionResult
}

data class CompanyPermissionDefinitionResult(
    val catalogVersion: String,
    val categories: List<CompanyPermissionCategoryDefinitionResult>,
    val presets: List<CompanyPermissionPresetDefinitionResult>,
)

data class CompanyPermissionCategoryDefinitionResult(
    val code: String,
    val name: String,
    val permissions: List<CompanyPermissionDefinitionItemResult>,
)

data class CompanyPermissionDefinitionItemResult(
    val code: String,
    val name: String,
    val description: String,
)

data class CompanyPermissionPresetDefinitionResult(
    val role: CompanyPermissionPreset,
    val permissionCodes: List<String>,
)

package kr.co.mate.mate_api.adapter.input.web.companymembership.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPermissionDefinitionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.DeletedCompanyPositionResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import java.time.OffsetDateTime

data class CompanyPermissionDefinitionResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "v1")
    val catalogVersion: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val categories: List<CompanyPermissionCategoryDefinitionResponse>,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val presets: List<CompanyPermissionPresetDefinitionResponse>,
)

data class CompanyPermissionCategoryDefinitionResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val code: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val permissions: List<CompanyPermissionDefinitionItemResponse>,
)

data class CompanyPermissionDefinitionItemResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val code: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val description: String,
)

data class CompanyPermissionPresetDefinitionResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val role: CompanyPermissionPreset,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val permissionCodes: List<String>,
)

data class CompanyPositionResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val id: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val type: CompanyPositionType,
    @field:Schema(description = "type이 REPRESENTATIVE인지에서 계산한 시스템 직급 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    val system: Boolean,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
    val version: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time")
    val createdAt: OffsetDateTime,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time")
    val updatedAt: OffsetDateTime,
)

data class DeletedCompanyPositionResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val positionId: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
    val version: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time")
    val deletedAt: OffsetDateTime,
)

fun CompanyPermissionDefinitionResult.toResponse(): CompanyPermissionDefinitionResponse =
    CompanyPermissionDefinitionResponse(
        catalogVersion,
        categories.map { category ->
            CompanyPermissionCategoryDefinitionResponse(
                category.code,
                category.name,
                category.permissions.map { permission ->
                    CompanyPermissionDefinitionItemResponse(permission.code, permission.name, permission.description)
                },
            )
        },
        presets.map { preset -> CompanyPermissionPresetDefinitionResponse(preset.role, preset.permissionCodes) },
    )

fun CompanyPositionResult.toResponse(): CompanyPositionResponse =
    CompanyPositionResponse(
        id = id,
        name = name,
        type = type,
        system = type == CompanyPositionType.REPRESENTATIVE,
        version = version,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

fun DeletedCompanyPositionResult.toResponse(): DeletedCompanyPositionResponse =
    DeletedCompanyPositionResponse(positionId, version, deletedAt)

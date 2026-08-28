package kr.co.mate.mate_api.adapter.input.web.companymembership.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionResult

/** 화면이 현재 회사의 실제 leaf permission을 판단하는 bootstrap 응답이다. */
data class CurrentCompanyPermissionResponse(
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val membershipId: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val companyId: Long,
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val permissionCodes: List<String>,
)

fun CurrentCompanyPermissionResult.toResponse(): CurrentCompanyPermissionResponse =
    CurrentCompanyPermissionResponse(membershipId, companyId, permissions.map { it.name })

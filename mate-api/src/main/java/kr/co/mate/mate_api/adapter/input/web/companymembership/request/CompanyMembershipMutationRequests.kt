package kr.co.mate.mate_api.adapter.input.web.companymembership.request

import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Positive

data class ChangeCompanyMembershipPermissionsRequest(
    @field:Positive val expectedVersion: Long,
    @field:NotEmpty val permissionCodes: List<String>,
)

data class ChangeCompanyMembershipPositionRequest(
    @field:Positive val expectedVersion: Long,
    @field:Positive val positionId: Long,
)

data class DemoteMyCompanyMembershipRequest(
    @field:Positive val expectedVersion: Long,
    @field:NotEmpty val permissionCodes: List<String>,
    @field:Positive val positionId: Long?,
)

data class EndMyCompanyMembershipRequest(
    @field:Positive val expectedVersion: Long,
)

package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.request

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset

data class CreateCompanyMembershipInvitationRequest(
    @field:NotBlank @field:Email @field:Size(max = 254)
    val email: String,
    @field:NotBlank @field:Size(max = 100)
    val inviteeDisplayName: String,
    val representative: Boolean,
    @field:Positive
    val positionId: Long?,
    @field:Size(max = 30)
    val proposedPositionName: String?,
    val preset: CompanyPermissionPreset?,
    @field:NotNull @field:Size(max = 15)
    val extraPermissionCodes: List<String> = emptyList(),
    @field:Size(max = 500)
    val message: String?,
)

data class UpdateCompanyMembershipInvitationRequest(
    @field:Positive
    val expectedVersion: Long,
    @field:NotBlank @field:Size(max = 100)
    val inviteeDisplayName: String,
    val representative: Boolean,
    @field:Positive
    val positionId: Long?,
    @field:Size(max = 30)
    val proposedPositionName: String?,
    val preset: CompanyPermissionPreset?,
    @field:NotNull @field:Size(max = 15)
    val extraPermissionCodes: List<String> = emptyList(),
    @field:Size(max = 500)
    val message: String?,
)

data class ResendCompanyMembershipInvitationRequest(
    @field:Positive
    val expectedVersion: Long,
)

class PreviewCompanyMembershipInvitationRequest(
    @field:NotBlank @field:Size(min = 32, max = 256)
    val token: String,
) {
    override fun toString(): String = "PreviewCompanyMembershipInvitationRequest(token=[REDACTED])"
}

data class DecideCompanyMembershipInvitationRequest(
    @field:Positive
    val expectedVersion: Long,
)

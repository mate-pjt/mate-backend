package kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset

/** 대표자 여부와 일반 직급 선택 중 승인받을 소속 정보를 제출한다. */
data class CreateCompanyMembershipRequestRequest(
    @field:Positive
    val companyId: Long,
    val representative: Boolean,
    @field:Positive
    val positionId: Long?,
    @field:Size(max = 30)
    val proposedPositionName: String?,
    @field:Size(max = 500)
    val message: String?,
)

data class ApproveCompanyMembershipRequestRequest(
    @field:Positive
    val expectedVersion: Long,
    val representative: Boolean,
    @field:Positive
    val positionId: Long?,
    @field:Size(max = 30)
    val positionName: String?,
    val preset: CompanyPermissionPreset?,
    @field:NotNull
    @field:Size(max = 15)
    val extraPermissionCodes: List<String> = emptyList(),
)

data class RejectCompanyMembershipRequestRequest(
    @field:Positive
    val expectedVersion: Long,
    @field:NotBlank
    @field:Size(max = 300)
    val reason: String,
)

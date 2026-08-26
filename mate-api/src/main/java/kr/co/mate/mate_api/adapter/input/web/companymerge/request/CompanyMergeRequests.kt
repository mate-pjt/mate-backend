package kr.co.mate.mate_api.adapter.input.web.companymerge.request

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import java.util.UUID

data class RequestCompanyMergeRequest(
    @field:Positive val expectedRevision: Long,
    @field:Size(max = 1000) val message: String?,
)

data class CompanyMergeMemberDraftRequest(
    val representative: Boolean?,
    @field:Positive val targetPositionId: Long?,
    @field:Size(max = 30) val targetPositionName: String?,
    val permissionPreset: CompanyPermissionPreset?,
    @field:Size(max = 30) val extraPermissionCodes: List<String> = emptyList(),
)

data class DecideCompanyMergeMemberRequest(
    @field:Positive val expectedRevision: Long,
    val decision: CompanyMergeMemberReviewDecision,
    @field:Valid val draft: CompanyMergeMemberDraftRequest?,
)

data class DecideCompanyMergeMembersRequest(
    @field:Positive val expectedRevision: Long,
    @field:Positive val sourcePositionId: Long?,
    @field:Size(max = 200) val sourceMembershipIds: Set<Long> = emptySet(),
    val decision: CompanyMergeMemberReviewDecision,
    @field:Valid val draft: CompanyMergeMemberDraftRequest?,
)

data class DecideCompanyMergeManualSettingsRequest(
    @field:Positive val expectedRevision: Long,
    val decision: CompanyMergeManualSettingsDecision,
)

data class CompanyMergeRevisionRequest(
    @field:Positive val expectedRevision: Long,
)

data class RejectCompanyMergeRequest(
    @field:Positive val expectedRevision: Long,
    @field:NotBlank @field:Size(max = 500) val reason: String,
)

data class SubmitCompanyMergeContactRequest(
    @field:Positive val expectedRevision: Long,
    val idempotencyKey: UUID,
    @field:NotBlank @field:Size(max = 1000) val message: String,
)

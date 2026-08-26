package kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

interface CompanyMembershipInvitationManagementUseCase {
    fun create(command: CreateCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult

    fun update(command: UpdateCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult

    fun cancel(command: CancelCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult

    fun resend(command: ResendCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult
}

fun interface CompanyMembershipInvitationCompanyQueryUseCase {
    fun findPage(query: CompanyMembershipInvitationCompanyPageQuery): CompanyMembershipInvitationPageResult
}

fun interface CompanyMembershipInvitationCompanyDetailUseCase {
    fun get(query: CompanyMembershipInvitationCompanyDetailQuery): CompanyMembershipInvitationResult
}

fun interface CompanyMembershipInvitationPreviewUseCase {
    fun preview(command: PreviewCompanyMembershipInvitationCommand): CompanyMembershipInvitationHandoffResult
}

interface CompanyMembershipInvitationAcceptanceUseCase {
    fun resume(command: ResumeCompanyMembershipInvitationCommand): CompanyMembershipInvitationContextResult

    fun accept(command: AcceptCompanyMembershipInvitationCommand): CompanyMembershipInvitationAcceptedResult

    fun decline(command: DeclineCompanyMembershipInvitationCommand): CompanyMembershipInvitationContextResult
}

data class CreateCompanyMembershipInvitationCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val email: String,
    val inviteeDisplayName: String?,
    val representative: Boolean,
    val positionId: Long?,
    val proposedPositionName: String?,
    val preset: CompanyPermissionPreset?,
    val extraPermissionCodes: List<String>,
    val message: String?,
)

data class UpdateCompanyMembershipInvitationCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val invitationId: Long,
    val expectedVersion: Long,
    val inviteeDisplayName: String?,
    val representative: Boolean,
    val positionId: Long?,
    val proposedPositionName: String?,
    val preset: CompanyPermissionPreset?,
    val extraPermissionCodes: List<String>,
    val message: String?,
)

data class CancelCompanyMembershipInvitationCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val invitationId: Long,
    val expectedVersion: Long,
)

data class ResendCompanyMembershipInvitationCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val invitationId: Long,
    val expectedVersion: Long,
)

data class CompanyMembershipInvitationCompanyPageQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val page: Int,
    val size: Int,
)

data class CompanyMembershipInvitationCompanyDetailQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val invitationId: Long,
)

class PreviewCompanyMembershipInvitationCommand(
    val rawInvitationToken: String,
) {
    override fun toString(): String = "PreviewCompanyMembershipInvitationCommand(rawInvitationToken=[REDACTED])"
}

class ResumeCompanyMembershipInvitationCommand(
    val accountId: Long,
    val rawHandoff: String?,
) {
    override fun toString(): String = "ResumeCompanyMembershipInvitationCommand(accountId=$accountId, rawHandoff=[REDACTED])"
}

class AcceptCompanyMembershipInvitationCommand(
    val accountId: Long,
    val rawHandoff: String?,
    val expectedVersion: Long,
) {
    override fun toString(): String =
        "AcceptCompanyMembershipInvitationCommand(accountId=$accountId, rawHandoff=[REDACTED], expectedVersion=$expectedVersion)"
}

class DeclineCompanyMembershipInvitationCommand(
    val accountId: Long,
    val rawHandoff: String?,
    val expectedVersion: Long,
) {
    override fun toString(): String =
        "DeclineCompanyMembershipInvitationCommand(accountId=$accountId, rawHandoff=[REDACTED], expectedVersion=$expectedVersion)"
}

data class CompanyMembershipInvitationCapabilities(
    val canInvite: Boolean,
    val canEditPosition: Boolean,
    val canManagePermissions: Boolean,
    val canInviteRepresentative: Boolean,
)

data class CompanyMembershipInvitationPositionResult(
    val positionId: Long?,
    val name: String,
)

data class CompanyMembershipInvitationDeliveryResult(
    val version: Long,
    val status: CompanyMembershipInvitationMailStatus,
)

data class CompanyMembershipInvitationResult(
    val invitationId: Long,
    val companyId: Long,
    val companyName: String,
    val companyBusinessNumber: String,
    val invitedEmail: String,
    val inviteeDisplayName: String,
    val registeredAccount: Boolean,
    val representative: Boolean,
    val position: CompanyMembershipInvitationPositionResult?,
    val role: CompanyRole,
    val permissions: Set<CompanyPermission>,
    val message: String?,
    val status: CompanyMembershipInvitationStatus,
    val version: Long,
    val expiresAt: OffsetDateTime,
    val delivery: CompanyMembershipInvitationDeliveryResult,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
)

data class CompanyMembershipInvitationPageResult(
    val content: List<CompanyMembershipInvitationResult>,
    val capabilities: CompanyMembershipInvitationCapabilities,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements - 1L) / size + 1L).toInt()
}

/** 로그인 전 공개 정보와 15분간 이어보기에 쓸 비밀값을 분리해 비밀값이 JSON 응답에 섞이지 않게 한다. */
class CompanyMembershipInvitationHandoffResult(
    val context: CompanyMembershipInvitationContextResult,
    val rawHandoff: String,
    val handoffExpiresAt: OffsetDateTime,
) {
    override fun toString(): String =
        "CompanyMembershipInvitationHandoffResult(context=$context, rawHandoff=[REDACTED], handoffExpiresAt=$handoffExpiresAt)"
}

data class CompanyMembershipInvitationContextResult(
    val invitationId: Long,
    val companyId: Long,
    val companyName: String,
    val companyBusinessNumber: String,
    val inviteeDisplayName: String,
    val representative: Boolean,
    val position: CompanyMembershipInvitationPositionResult?,
    val role: CompanyRole,
    val permissions: Set<CompanyPermission>,
    val message: String?,
    val version: Long,
    val expiresAt: OffsetDateTime,
    val emailMatched: Boolean?,
    val canAccept: Boolean,
)

data class CompanyMembershipInvitationAcceptedResult(
    val invitationId: Long,
    val membershipId: Long,
    val companyId: Long,
    val position: CompanyMembershipInvitationPositionResult,
    val role: CompanyRole,
    val permissions: Set<CompanyPermission>,
)

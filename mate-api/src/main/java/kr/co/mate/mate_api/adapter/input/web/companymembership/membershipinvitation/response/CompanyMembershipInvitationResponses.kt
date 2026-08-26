package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.response

import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptedResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationContextResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationDeliveryResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import java.time.OffsetDateTime

data class CompanyMembershipInvitationPositionResponse(
    val positionId: Long?,
    val name: String,
)

data class CompanyMembershipInvitationDeliveryResponse(
    val version: Long,
    val status: CompanyMembershipInvitationMailStatus,
)

data class CompanyMembershipInvitationResponse(
    val invitationId: Long,
    val companyId: Long,
    val companyName: String,
    val companyBusinessNumber: String,
    val invitedEmail: String,
    val inviteeDisplayName: String,
    val registeredAccount: Boolean,
    val representative: Boolean,
    val position: CompanyMembershipInvitationPositionResponse?,
    val role: CompanyRole,
    val permissions: List<String>,
    val message: String?,
    val status: CompanyMembershipInvitationStatus,
    val version: Long,
    val expiresAt: OffsetDateTime,
    val delivery: CompanyMembershipInvitationDeliveryResponse,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
)

data class CompanyMembershipInvitationCapabilitiesResponse(
    val canInvite: Boolean,
    val canEditPosition: Boolean,
    val canManagePermissions: Boolean,
    val canInviteRepresentative: Boolean,
)

data class CompanyMembershipInvitationPageResponse(
    val content: List<CompanyMembershipInvitationResponse>,
    val capabilities: CompanyMembershipInvitationCapabilitiesResponse,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
)

data class CompanyMembershipInvitationContextResponse(
    val invitationId: Long,
    val companyId: Long,
    val companyName: String,
    val companyBusinessNumber: String,
    val inviteeDisplayName: String,
    val representative: Boolean,
    val position: CompanyMembershipInvitationPositionResponse?,
    val role: CompanyRole,
    val permissions: List<String>,
    val message: String?,
    val version: Long,
    val expiresAt: OffsetDateTime,
    val emailMatched: Boolean?,
    val canAccept: Boolean,
)

data class CompanyMembershipInvitationAcceptedResponse(
    val invitationId: Long,
    val membershipId: Long,
    val companyId: Long,
    val position: CompanyMembershipInvitationPositionResponse,
    val role: CompanyRole,
    val permissions: List<String>,
)

fun CompanyMembershipInvitationResult.toResponse() =
    CompanyMembershipInvitationResponse(
        invitationId,
        companyId,
        companyName,
        companyBusinessNumber,
        invitedEmail,
        inviteeDisplayName,
        registeredAccount,
        representative,
        position?.toResponse(),
        role,
        permissions.map { it.name }.sorted(),
        message,
        status,
        version,
        expiresAt,
        delivery.toResponse(),
        createdAt,
        updatedAt,
        completedAt,
    )

fun CompanyMembershipInvitationPageResult.toResponse() =
    CompanyMembershipInvitationPageResponse(
        content.map(CompanyMembershipInvitationResult::toResponse),
        capabilities.toResponse(),
        page,
        size,
        totalElements,
        totalPages,
    )

fun CompanyMembershipInvitationContextResult.toResponse() =
    CompanyMembershipInvitationContextResponse(
        invitationId,
        companyId,
        companyName,
        companyBusinessNumber,
        inviteeDisplayName,
        representative,
        position?.toResponse(),
        role,
        permissions.map { it.name }.sorted(),
        message,
        version,
        expiresAt,
        emailMatched,
        canAccept,
    )

fun CompanyMembershipInvitationAcceptedResult.toResponse() =
    CompanyMembershipInvitationAcceptedResponse(
        invitationId,
        membershipId,
        companyId,
        position.toResponse(),
        role,
        permissions.map { it.name }.sorted(),
    )

private fun CompanyMembershipInvitationPositionResult.toResponse() = CompanyMembershipInvitationPositionResponse(positionId, name)

private fun CompanyMembershipInvitationDeliveryResult.toResponse() = CompanyMembershipInvitationDeliveryResponse(version, status)

private fun CompanyMembershipInvitationCapabilities.toResponse() =
    CompanyMembershipInvitationCapabilitiesResponse(canInvite, canEditPosition, canManagePermissions, canInviteRepresentative)

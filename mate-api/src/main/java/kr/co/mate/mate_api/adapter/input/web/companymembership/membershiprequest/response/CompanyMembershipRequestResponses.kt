package kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.response

import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationAvailability
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCompanyResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.time.OffsetDateTime

/**
 * 신청 준비 화면에서 신청자·회사·선택 가능 직급과 현재 가능 여부를 함께 제공한다.
 * googleVerifiedEmail은 네이버 로그인 이메일도 담는다. 이미 쓰는 화면이 있어 이름은 그대로 둔다.
 */
data class CompanyMembershipApplicationContextResponse(
    val accountName: String?,
    val googleVerifiedEmail: String?,
    val company: CompanyMembershipRequestCompanyResponse,
    val positions: List<CompanyMembershipRequestPositionResponse>,
    val availability: CompanyMembershipApplicationAvailability,
)

/** 신청자가 회사를 확인할 때 쓰는 요약으로, 대표자 이름은 가린 값만 제공한다. */
data class CompanyMembershipRequestCompanyResponse(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val baseAddress: String?,
    val verificationStatus: CompanyVerificationStatus,
    val maskedRepresentativeName: String?,
    val primaryIndustryName: String?,
)

data class CompanyMembershipRequestPositionResponse(
    val positionId: Long,
    val name: String,
)

/** 본인의 신청 요청값, 현재 상태와 종료 결과를 보여주는 HTTP 응답이다. */
data class CompanyMembershipRequestResponse(
    val requestId: Long,
    val company: CompanyMembershipRequestCompanyResponse,
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val requestedPositionName: String?,
    val proposedPositionName: String?,
    val message: String?,
    val status: CompanyMembershipRequestStatus,
    val version: Long,
    val rejectionReason: String?,
    val appliedRepresentative: Boolean?,
    val appliedPositionId: Long?,
    val appliedPositionName: String?,
    val appliedMembershipId: Long?,
    val appliedRole: CompanyRole?,
    val appliedPermissions: Set<CompanyPermission>,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
)

data class CompanyMembershipRequestReviewPageResponse(
    val content: List<CompanyMembershipRequestReviewResponse>,
    val capabilities: CompanyMembershipRequestReviewCapabilitiesResponse,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
)

data class CompanyMembershipRequestReviewResponse(
    val requestId: Long,
    val accountId: Long,
    val accountName: String?,
    val googleVerifiedEmail: String?,
    val companyId: Long,
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val requestedPositionName: String?,
    val proposedPositionName: String?,
    val message: String?,
    val status: CompanyMembershipRequestStatus,
    val version: Long,
    val rejectionReason: String?,
    val appliedRepresentative: Boolean?,
    val appliedPositionId: Long?,
    val appliedPositionName: String?,
    val appliedMembershipId: Long?,
    val appliedRole: CompanyRole?,
    val appliedPermissions: Set<CompanyPermission>,
    val capabilities: CompanyMembershipRequestReviewCapabilitiesResponse,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
)

data class CompanyMembershipRequestReviewCapabilitiesResponse(
    val canReview: Boolean,
    val canEditPosition: Boolean,
    val canManagePermissions: Boolean,
    val canApproveRepresentative: Boolean,
)

/** 신청 준비 application 결과를 개인정보 범위를 유지하며 HTTP 응답으로 변환한다. */
fun CompanyMembershipApplicationContextResult.toResponse() =
    CompanyMembershipApplicationContextResponse(
        accountName,
        googleVerifiedEmail?.value,
        company.toResponse(),
        positions.map(CompanyMembershipRequestPositionResult::toResponse),
        availability,
    )

/** 신청 application 결과를 HTTP 응답으로 변환한다. */
fun CompanyMembershipRequestResult.toResponse() =
    CompanyMembershipRequestResponse(
        requestId,
        company.toResponse(),
        requestedRepresentative,
        requestedPositionId,
        requestedPositionName,
        proposedPositionName,
        message,
        status,
        version,
        rejectionReason,
        appliedRepresentative,
        appliedPositionId,
        appliedPositionName,
        appliedMembershipId,
        appliedRole,
        appliedPermissions,
        createdAt,
        updatedAt,
        completedAt,
    )

fun CompanyMembershipRequestReviewPageResult.toResponse() =
    CompanyMembershipRequestReviewPageResponse(
        content.map(CompanyMembershipRequestReviewResult::toResponse),
        capabilities.toResponse(),
        page,
        size,
        totalElements,
        totalPages,
    )

fun CompanyMembershipRequestReviewResult.toResponse() =
    CompanyMembershipRequestReviewResponse(
        requestId,
        accountId,
        accountName,
        googleVerifiedEmail?.value,
        companyId,
        requestedRepresentative,
        requestedPositionId,
        requestedPositionName,
        proposedPositionName,
        message,
        status,
        version,
        rejectionReason,
        appliedRepresentative,
        appliedPositionId,
        appliedPositionName,
        appliedMembershipId,
        appliedRole,
        appliedPermissions,
        capabilities.toResponse(),
        createdAt,
        updatedAt,
        completedAt,
    )

private fun CompanyMembershipRequestReviewCapabilities.toResponse() =
    CompanyMembershipRequestReviewCapabilitiesResponse(canReview, canEditPosition, canManagePermissions, canApproveRepresentative)

private fun CompanyMembershipRequestCompanyResult.toResponse() =
    CompanyMembershipRequestCompanyResponse(
        companyId,
        companyName,
        businessNumber,
        baseAddress,
        verificationStatus,
        maskedRepresentativeName,
        primaryIndustryName,
    )

private fun CompanyMembershipRequestPositionResult.toResponse() = CompanyMembershipRequestPositionResponse(positionId, name)

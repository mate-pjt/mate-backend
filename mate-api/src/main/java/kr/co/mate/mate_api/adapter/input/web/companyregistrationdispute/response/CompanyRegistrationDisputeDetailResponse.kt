package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.response

import kr.co.mate.mate_api.adapter.input.web.companymerge.response.CompanyMergeProposalDecisionResponse
import kr.co.mate.mate_api.adapter.input.web.companymerge.response.CompanyMergeProposalSummaryResponse
import kr.co.mate.mate_api.adapter.input.web.companymerge.response.CompanyMergeReviewOpeningResponse
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompanyDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeVerificationEvidenceResult
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.LocalDate
import java.time.OffsetDateTime

/** 관리자 심사 화면에 필요한 사건 상세 항목을 반환한다. */
data class CompanyRegistrationDisputeDetailResponse(
    val case: CaseResponse,
    val companies: CompaniesResponse,
    val businessIdentity: BusinessIdentityResponse,
    val verificationEvidence: VerificationEvidenceResponse,
    val contacts: ContactHistoryResponse,
    val cleanup: CleanupResponse?,
    val decisions: DecisionHistoryResponse,
)

/** 기존 심사 필드에 제안·응답·개시 요약과 현재 거절 주체를 optional 필드로 추가한 HTTP 사건 응답이다. */
data class CaseResponse(
    val caseId: Long,
    val type: CompanyMergeCaseType,
    val status: CompanyMergeCaseStatus,
    val currentReviewReason: CompanyRegistrationDisputeReviewReason?,
    val revision: Long,
    val businessNumber: String,
    val initiatedByAccountId: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val decisionDueAt: OffsetDateTime?,
    val reviewRequest: ReviewRequestResponse?,
    val rejection: RejectionResponse?,
    val appeal: AppealResponse?,
    val finalization: FinalizationResponse?,
    val cleanupStartedAt: OffsetDateTime?,
    val cleanupCompletedAt: OffsetDateTime?,
    val proposal: CompanyMergeProposalSummaryResponse? = null,
    val proposalResponse: CompanyMergeProposalDecisionResponse? = null,
    val reviewOpening: CompanyMergeReviewOpeningResponse? = null,
    val rejectionOrigin: CompanyMergeRejectionOrigin? = null,
)

data class ReviewRequestResponse(
    val requestedByAccountId: Long,
    val requestedAt: OffsetDateTime,
    val message: String?,
)

data class RejectionResponse(
    val rejectedByAccountId: Long,
    val reason: String,
    val rejectedAt: OffsetDateTime,
    val appealDueAt: OffsetDateTime,
)

data class AppealResponse(
    val submittedByAccountId: Long,
    val submittedAt: OffsetDateTime,
)

data class FinalizationResponse(
    val finalizedByAccountId: Long,
    val finalizedAt: OffsetDateTime,
    val finalizedMemberCount: Int,
)

data class CompaniesResponse(
    val verified: CompanyResponse,
    val source: CompanyResponse,
)

data class CompanyResponse(
    val id: Long,
    val name: String,
    val verificationStatus: String,
    val deletedAt: OffsetDateTime?,
)

data class BusinessIdentityResponse(
    val status: String,
    val verifiedCompanyId: Long?,
    val unverifiedCompanyId: Long?,
    val verifiedAt: OffsetDateTime?,
    val verificationEvidencePurgedAt: OffsetDateTime?,
)

data class VerificationEvidenceResponse(
    val evidenceType: CompanyRegistrationDisputeEvidenceType,
    val documentType: String?,
    val versionStatus: String?,
    val detectedDocumentKind: String?,
    val issueDate: LocalDate?,
    val businessNumberNormalized: String?,
    val openingDate: LocalDate?,
    val outcome: String?,
    val rejectionReason: String?,
    val ntsAuthenticityStatus: String?,
    val ntsAuthenticityCheckedAt: OffsetDateTime?,
    val ntsBusinessStatus: String?,
    val ntsBusinessStatusCheckedAt: OffsetDateTime?,
    val naraLookupStatus: String?,
    val naraCheckedAt: OffsetDateTime?,
    val verifiedAt: OffsetDateTime?,
)

data class ContactHistoryResponse(
    val items: List<ContactResponse>,
    val hasMore: Boolean,
)

data class ContactResponse(
    val id: Long,
    val type: CompanyMergeContactType,
    val actorAccountId: Long,
    val message: String,
    val createdAt: OffsetDateTime,
)

data class CleanupResponse(
    val state: String,
    val attemptCount: Int,
    val nextAttemptAt: OffsetDateTime?,
    val lastStartedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
)

data class DecisionHistoryResponse(
    val items: List<DecisionResponse>,
    val hasMore: Boolean,
)

data class DecisionResponse(
    val id: Long,
    val reviewReason: CompanyRegistrationDisputeReviewReason,
    val decision: CompanyRegistrationDisputeDecision,
    val expectedRevision: Long,
    val resultRevision: Long,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
    val decisionReason: String,
    val userResponse: String,
    val decidedAt: OffsetDateTime,
)

/**
 * 실제 신청과 별도 검토 개시를 구분하는 additive HTTP 필드로 상세 결과를 변환한다.
 * @receiver 운영 심사 상세의 application 결과
 * @return 기존 필드와 제안·응답·개시 요약을 포함한 HTTP 응답
 */
fun CompanyRegistrationDisputeDetailResult.toResponse() =
    CompanyRegistrationDisputeDetailResponse(
        case =
            CaseResponse(
                case.caseId,
                case.type,
                case.status,
                case.currentReviewReason,
                case.revision,
                case.businessNumber,
                case.initiatedByAccountId,
                case.createdAt,
                case.updatedAt,
                case.decisionDueAt,
                case.reviewRequest?.let { ReviewRequestResponse(it.requestedByAccountId, it.requestedAt, it.message) },
                case.rejection?.let { RejectionResponse(it.rejectedByAccountId, it.reason, it.rejectedAt, it.appealDueAt) },
                case.appeal?.let { AppealResponse(it.submittedByAccountId, it.submittedAt) },
                case.finalization?.let { FinalizationResponse(it.finalizedByAccountId, it.finalizedAt, it.finalizedMemberCount) },
                case.cleanupStartedAt,
                case.cleanupCompletedAt,
                case.proposal?.let { CompanyMergeProposalSummaryResponse(it.message, it.proposedAt, it.responseDueAt) },
                case.proposalResponse?.let { CompanyMergeProposalDecisionResponse(it.decision, it.respondedAt, it.reason) },
                case.reviewOpening?.let { CompanyMergeReviewOpeningResponse(it.openedAt, it.origin) },
                case.rejectionOrigin,
            ),
        companies = CompaniesResponse(companies.verified.toResponse(), companies.source.toResponse()),
        businessIdentity =
            BusinessIdentityResponse(
                businessIdentity.status,
                businessIdentity.verifiedCompanyId,
                businessIdentity.unverifiedCompanyId,
                businessIdentity.verifiedAt,
                businessIdentity.verificationEvidencePurgedAt,
            ),
        verificationEvidence = verificationEvidence.toResponse(),
        contacts =
            ContactHistoryResponse(
                contacts.items.map {
                    ContactResponse(it.id, it.type, it.actorAccountId, it.message, it.createdAt)
                },
                contacts.hasMore,
            ),
        cleanup = cleanup?.let { CleanupResponse(it.state, it.attemptCount, it.nextAttemptAt, it.lastStartedAt, it.completedAt) },
        decisions =
            DecisionHistoryResponse(
                decisions.items.map {
                    DecisionResponse(
                        it.id,
                        it.reviewReason,
                        it.decision,
                        it.expectedRevision,
                        it.resultRevision,
                        it.actorPrincipal,
                        it.actorOperatorId,
                        it.decisionReason,
                        it.userResponse,
                        it.decidedAt,
                    )
                },
                decisions.hasMore,
            ),
    )

private fun CompanyRegistrationDisputeCompanyDetailResult.toResponse() = CompanyResponse(id, name, verificationStatus, deletedAt)

private fun CompanyRegistrationDisputeVerificationEvidenceResult.toResponse() =
    VerificationEvidenceResponse(
        evidenceType,
        documentType,
        versionStatus,
        detectedDocumentKind,
        issueDate,
        businessNumberNormalized,
        openingDate,
        outcome,
        rejectionReason,
        ntsAuthenticityStatus,
        ntsAuthenticityCheckedAt,
        ntsBusinessStatus,
        ntsBusinessStatusCheckedAt,
        naraLookupStatus,
        naraCheckedAt,
        verifiedAt,
    )

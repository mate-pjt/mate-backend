package kr.co.mate.mate_api.application.port.input.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposal
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponse
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpening
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.LocalDate
import java.time.OffsetDateTime

/** 운영 심사 화면에 필요한 한 사건의 상세 항목을 정해진 개수만 조회한다. */
fun interface CompanyRegistrationDisputeDetailUseCase {
    /**
     * 실제 신청과 제안 응답·검토 개시를 구분한 사건 상세를 반환한다.
     * @param caseId 조회할 양수 사건 ID
     * @return 회사·인증·연락·정리·판정 및 제안 처리 이력
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력이 잘못되거나 사건이 없으면 실패한다.
     */
    fun get(caseId: Long): CompanyRegistrationDisputeDetailResult
}

data class CompanyRegistrationDisputeDetailResult(
    val case: CompanyRegistrationDisputeCaseDetailResult,
    val companies: CompanyRegistrationDisputeCompaniesResult,
    val businessIdentity: CompanyRegistrationDisputeBusinessIdentityResult,
    val verificationEvidence: CompanyRegistrationDisputeVerificationEvidenceResult,
    val contacts: CompanyRegistrationDisputeContactHistoryResult,
    val cleanup: CompanyRegistrationDisputeCleanupResult?,
    val decisions: CompanyRegistrationDisputeDecisionHistoryResult,
)

/** 운영자가 실제 신청·응답·개시 및 현재 거절 주체를 구분할 사건 상세 결과다. */
data class CompanyRegistrationDisputeCaseDetailResult(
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
    val reviewRequest: CompanyRegistrationDisputeReviewRequestResult?,
    val rejection: CompanyRegistrationDisputeRejectionResult?,
    val appeal: CompanyRegistrationDisputeAppealResult?,
    val finalization: CompanyRegistrationDisputeFinalizationResult?,
    val cleanupStartedAt: OffsetDateTime?,
    val cleanupCompletedAt: OffsetDateTime?,
    val proposal: CompanyMergeProposal? = null,
    val proposalResponse: CompanyMergeProposalResponse? = null,
    val reviewOpening: CompanyMergeReviewOpening? = null,
    val rejectionOrigin: CompanyMergeRejectionOrigin? = null,
)

data class CompanyRegistrationDisputeReviewRequestResult(
    val requestedByAccountId: Long,
    val requestedAt: OffsetDateTime,
    val message: String?,
)

data class CompanyRegistrationDisputeRejectionResult(
    val rejectedByAccountId: Long,
    val reason: String,
    val rejectedAt: OffsetDateTime,
    val appealDueAt: OffsetDateTime,
)

data class CompanyRegistrationDisputeAppealResult(
    val submittedByAccountId: Long,
    val submittedAt: OffsetDateTime,
)

data class CompanyRegistrationDisputeFinalizationResult(
    val finalizedByAccountId: Long,
    val finalizedAt: OffsetDateTime,
    val finalizedMemberCount: Int,
)

data class CompanyRegistrationDisputeCompaniesResult(
    val verified: CompanyRegistrationDisputeCompanyDetailResult,
    val source: CompanyRegistrationDisputeCompanyDetailResult,
)

data class CompanyRegistrationDisputeCompanyDetailResult(
    val id: Long,
    val name: String,
    val verificationStatus: String,
    val deletedAt: OffsetDateTime?,
)

data class CompanyRegistrationDisputeBusinessIdentityResult(
    val status: String,
    val verifiedCompanyId: Long?,
    val unverifiedCompanyId: Long?,
    val verifiedAt: OffsetDateTime?,
    val verificationEvidencePurgedAt: OffsetDateTime?,
)

enum class CompanyRegistrationDisputeEvidenceType {
    LEGACY,
    DOCUMENT,
    PURGED,
}

data class CompanyRegistrationDisputeVerificationEvidenceResult(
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

data class CompanyRegistrationDisputeContactHistoryResult(
    val items: List<CompanyRegistrationDisputeContactResult>,
    val hasMore: Boolean,
)

data class CompanyRegistrationDisputeContactResult(
    val id: Long,
    val type: CompanyMergeContactType,
    val actorAccountId: Long,
    val message: String,
    val createdAt: OffsetDateTime,
)

data class CompanyRegistrationDisputeCleanupResult(
    val state: String,
    val attemptCount: Int,
    val nextAttemptAt: OffsetDateTime?,
    val lastStartedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
)

data class CompanyRegistrationDisputeDecisionHistoryResult(
    val items: List<CompanyRegistrationDisputeDecisionResult>,
    val hasMore: Boolean,
)

data class CompanyRegistrationDisputeDecisionResult(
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

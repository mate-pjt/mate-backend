package kr.co.mate.mate_api.application.port.out.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 한 사건의 회사, 검증 근거, 연락, 정리, 판정 이력을 정해진 개수만 조회한다. */
fun interface CompanyRegistrationDisputeDetailQueryPort {
    fun findDetail(
        caseId: Long,
        contactLimit: Int,
        decisionLimit: Int,
    ): CompanyRegistrationDisputeDetailReadModel?
}

data class CompanyRegistrationDisputeDetailReadModel(
    val overview: CompanyRegistrationDisputeOverviewReadModel,
    val verificationEvidence: CompanyRegistrationDisputeVerificationEvidenceReadModel,
    val contacts: BoundedCompanyRegistrationDisputeContacts,
    val cleanup: CompanyRegistrationDisputeCleanupReadModel?,
    val decisions: BoundedCompanyRegistrationDisputeDecisions,
)

data class CompanyRegistrationDisputeOverviewReadModel(
    val caseId: Long,
    val type: CompanyMergeCaseType,
    val status: CompanyMergeCaseStatus,
    val revision: Long,
    val businessNumber: String,
    val initiatedByAccountId: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val decisionDueAt: OffsetDateTime?,
    val reviewRequestedByAccountId: Long?,
    val reviewRequestedAt: OffsetDateTime?,
    val reviewRequestMessage: String?,
    val rejectedByAccountId: Long?,
    val rejectionReason: String?,
    val rejectedAt: OffsetDateTime?,
    val appealDueAt: OffsetDateTime?,
    val appealSubmittedByAccountId: Long?,
    val appealSubmittedAt: OffsetDateTime?,
    val finalizedByAccountId: Long?,
    val finalizedAt: OffsetDateTime?,
    val finalizedMemberCount: Int?,
    val cleanupStartedAt: OffsetDateTime?,
    val cleanupCompletedAt: OffsetDateTime?,
    val verifiedCompany: CompanyRegistrationDisputeCompanyReadModel,
    val sourceCompany: CompanyRegistrationDisputeCompanyReadModel,
    val identity: CompanyRegistrationDisputeBusinessIdentityReadModel,
    val verifiedDocumentVersionId: UUID?,
    val verifiedCompanyEvidencePurgedAt: OffsetDateTime?,
)

data class CompanyRegistrationDisputeCompanyReadModel(
    val id: Long,
    val name: String,
    val verificationStatus: String,
    val deletedAt: OffsetDateTime?,
)

data class CompanyRegistrationDisputeBusinessIdentityReadModel(
    val status: String,
    val verifiedCompanyId: Long?,
    val unverifiedCompanyId: Long?,
    val verifiedAt: OffsetDateTime?,
    val verificationEvidencePurgedAt: OffsetDateTime?,
)

data class CompanyRegistrationDisputeVerificationEvidenceReadModel(
    val evidenceType: CompanyRegistrationDisputeEvidenceType,
    val documentType: String? = null,
    val versionStatus: String? = null,
    val detectedDocumentKind: String? = null,
    val issueDate: LocalDate? = null,
    val businessNumberNormalized: String? = null,
    val openingDate: LocalDate? = null,
    val outcome: String? = null,
    val rejectionReason: String? = null,
    val ntsAuthenticityStatus: String? = null,
    val ntsAuthenticityCheckedAt: OffsetDateTime? = null,
    val ntsBusinessStatus: String? = null,
    val ntsBusinessStatusCheckedAt: OffsetDateTime? = null,
    val naraLookupStatus: String? = null,
    val naraCheckedAt: OffsetDateTime? = null,
    val verifiedAt: OffsetDateTime? = null,
)

data class BoundedCompanyRegistrationDisputeContacts(
    val items: List<CompanyRegistrationDisputeContactReadModel>,
    val hasMore: Boolean,
)

data class CompanyRegistrationDisputeContactReadModel(
    val id: Long,
    val type: CompanyMergeContactType,
    val actorAccountId: Long,
    val message: String,
    val createdAt: OffsetDateTime,
)

data class CompanyRegistrationDisputeCleanupReadModel(
    val state: String,
    val attemptCount: Int,
    val nextAttemptAt: OffsetDateTime?,
    val lastStartedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
)

data class BoundedCompanyRegistrationDisputeDecisions(
    val items: List<CompanyRegistrationDisputeDecisionReadModel>,
    val hasMore: Boolean,
)

data class CompanyRegistrationDisputeDecisionReadModel(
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

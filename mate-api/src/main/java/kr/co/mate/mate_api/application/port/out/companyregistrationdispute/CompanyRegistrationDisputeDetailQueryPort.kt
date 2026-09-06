package kr.co.mate.mate_api.application.port.out.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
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
import java.util.UUID

/** 한 사건의 회사, 검증 근거, 연락, 정리, 판정 이력을 정해진 개수만 조회한다. */
fun interface CompanyRegistrationDisputeDetailQueryPort {
    /**
     * 실제 신청과 별도 제안·응답·개시 사실을 구분해 읽는다.
     * @param caseId 심사할 사건 ID
     * @param contactLimit 최근 연락 이력의 최대 조회 개수
     * @param decisionLimit 최근 운영 판정의 최대 조회 개수
     * @return 사건 상세와 제한된 이력, 사건이 없으면 null
     */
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

/** 운영 심사에 필요한 회사·사건의 저장 사실이다. 제안 응답 이력은 현재 거절 상태와 독립적으로 보존한다. */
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
    val proposal: CompanyMergeProposal? = null,
    val proposalResponse: CompanyMergeProposalResponse? = null,
    val reviewOpening: CompanyMergeReviewOpening? = null,
    val rejectionOrigin: CompanyMergeRejectionOrigin? = null,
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

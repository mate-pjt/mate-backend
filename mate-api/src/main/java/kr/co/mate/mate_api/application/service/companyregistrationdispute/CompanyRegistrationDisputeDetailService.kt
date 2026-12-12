package kr.co.mate.mate_api.application.service.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeAppealResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeBusinessIdentityResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCaseDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCleanupResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompaniesResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompanyDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeContactHistoryResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeContactResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionHistoryResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDetailUseCase
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeFinalizationResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeRejectionResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeReviewRequestResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeVerificationEvidenceResult
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeCompanyReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeVerificationEvidenceReadModel
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewPolicy
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 저장된 사건 상세에 현재 심사 사유를 계산해 관리자 응답을 만든다. */
@Service
@Transactional(readOnly = true)
class CompanyRegistrationDisputeDetailService(
    private val queryPort: CompanyRegistrationDisputeDetailQueryPort,
    private val clock: Clock,
) : CompanyRegistrationDisputeDetailUseCase {
    private val reviewPolicy = CompanyRegistrationDisputeReviewPolicy()

    override fun get(caseId: Long): CompanyRegistrationDisputeDetailResult {
        if (caseId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        val detail =
            queryPort.findDetail(caseId, CONTACT_LIMIT, DECISION_LIMIT)
                ?: throw MateException(CompanyMergeErrorCode.CASE_NOT_FOUND)
        val overview = detail.overview
        val currentReason =
            reviewPolicy
                .actionRequired(
                    overview.type,
                    overview.status,
                    overview.reviewOpening?.openedAt,
                    overview.decisionDueAt,
                    overview.appealSubmittedAt,
                    OffsetDateTime.now(clock),
                )?.reason
        return detail.toResult(currentReason)
    }

    private companion object {
        const val CONTACT_LIMIT = 50
        const val DECISION_LIMIT = 20
    }
}

/** 실제 신청·거절과 별도 제안 응답·개시를 합치지 않고 운영 화면의 각 이력으로 보낸다. */
private fun CompanyRegistrationDisputeDetailReadModel.toResult(
    currentReason: CompanyRegistrationDisputeReviewReason?,
): CompanyRegistrationDisputeDetailResult {
    val o = overview
    return CompanyRegistrationDisputeDetailResult(
        case =
            CompanyRegistrationDisputeCaseDetailResult(
                o.caseId,
                o.type,
                o.status,
                currentReason,
                o.revision,
                o.businessNumber,
                o.initiatedByAccountId,
                o.createdAt,
                o.updatedAt,
                o.decisionDueAt,
                o.reviewRequestedAt?.let {
                    CompanyRegistrationDisputeReviewRequestResult(requireNotNull(o.reviewRequestedByAccountId), it, o.reviewRequestMessage)
                },
                o.rejectedAt?.let {
                    CompanyRegistrationDisputeRejectionResult(
                        requireNotNull(o.rejectedByAccountId),
                        requireNotNull(o.rejectionReason),
                        it,
                        requireNotNull(o.appealDueAt),
                    )
                },
                o.appealSubmittedAt?.let { CompanyRegistrationDisputeAppealResult(requireNotNull(o.appealSubmittedByAccountId), it) },
                o.finalizedAt?.let {
                    CompanyRegistrationDisputeFinalizationResult(
                        requireNotNull(o.finalizedByAccountId),
                        it,
                        requireNotNull(o.finalizedMemberCount),
                    )
                },
                o.cleanupStartedAt,
                o.cleanupCompletedAt,
                o.proposal,
                o.proposalResponse,
                o.reviewOpening,
                o.rejectionOrigin,
            ),
        companies = CompanyRegistrationDisputeCompaniesResult(o.verifiedCompany.toResult(), o.sourceCompany.toResult()),
        businessIdentity =
            CompanyRegistrationDisputeBusinessIdentityResult(
                o.identity.status,
                o.identity.verifiedCompanyId,
                o.identity.unverifiedCompanyId,
                o.identity.verifiedAt,
                o.identity.verificationEvidencePurgedAt,
            ),
        verificationEvidence = verificationEvidence.toResult(),
        contacts =
            CompanyRegistrationDisputeContactHistoryResult(
                contacts.items.map {
                    CompanyRegistrationDisputeContactResult(it.id, it.type, it.actorAccountId, it.message, it.createdAt)
                },
                contacts.hasMore,
            ),
        cleanup =
            cleanup?.let {
                CompanyRegistrationDisputeCleanupResult(it.state, it.attemptCount, it.nextAttemptAt, it.lastStartedAt, it.completedAt)
            },
        decisions =
            CompanyRegistrationDisputeDecisionHistoryResult(
                decisions.items.map {
                    CompanyRegistrationDisputeDecisionResult(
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
}

private fun CompanyRegistrationDisputeCompanyReadModel.toResult() =
    CompanyRegistrationDisputeCompanyDetailResult(id, name, verificationStatus, deletedAt)

private fun CompanyRegistrationDisputeVerificationEvidenceReadModel.toResult() =
    CompanyRegistrationDisputeVerificationEvidenceResult(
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

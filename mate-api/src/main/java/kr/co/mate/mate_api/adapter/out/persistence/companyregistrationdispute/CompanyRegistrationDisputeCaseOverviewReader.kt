package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeBusinessIdentityReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeCompanyReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeOverviewReadModel
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Component

/** case와 양쪽 회사·사업자번호 기준 pointer를 한 행으로 읽는다. */
@Component
internal class CompanyRegistrationDisputeCaseOverviewReader(
    private val dsl: DSLContext,
) {
    private val verified = COMPANIES.`as`("detail_verified_company")
    private val source = COMPANIES.`as`("detail_source_company")

    fun find(caseId: Long): CompanyRegistrationDisputeOverviewReadModel? =
        dsl
            .select(
                COMPANY_MERGE_CASES.ID,
                COMPANY_MERGE_CASES.TYPE,
                COMPANY_MERGE_CASES.STATUS,
                COMPANY_MERGE_CASES.REVISION,
                COMPANY_MERGE_CASES.BUSINESS_NUMBER,
                COMPANY_MERGE_CASES.INITIATED_BY_ACCOUNT_ID,
                COMPANY_MERGE_CASES.CREATED_AT,
                COMPANY_MERGE_CASES.UPDATED_AT,
                COMPANY_MERGE_CASES.DECISION_DUE_AT,
                COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_ACCOUNT_ID,
                COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT,
                COMPANY_MERGE_CASES.REVIEW_REQUEST_MESSAGE,
                COMPANY_MERGE_CASES.REJECTED_BY_ACCOUNT_ID,
                COMPANY_MERGE_CASES.REJECTION_REASON,
                COMPANY_MERGE_CASES.REJECTED_AT,
                COMPANY_MERGE_CASES.APPEAL_DUE_AT,
                COMPANY_MERGE_CASES.APPEAL_SUBMITTED_BY_ACCOUNT_ID,
                COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT,
                COMPANY_MERGE_CASES.FINALIZED_BY_ACCOUNT_ID,
                COMPANY_MERGE_CASES.FINALIZED_AT,
                COMPANY_MERGE_CASES.FINALIZED_MEMBER_COUNT,
                COMPANY_MERGE_CASES.CLEANUP_STARTED_AT,
                COMPANY_MERGE_CASES.CLEANUP_COMPLETED_AT,
                verified.ID,
                verified.COMPANY_NAME,
                verified.VERIFICATION_STATUS,
                verified.DELETED_AT,
                verified.VERIFIED_BY_DOCUMENT_VERSION_ID,
                verified.VERIFICATION_EVIDENCE_PURGED_AT,
                source.ID,
                source.COMPANY_NAME,
                source.VERIFICATION_STATUS,
                source.DELETED_AT,
                BUSINESS_IDENTITIES.STATUS,
                BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID,
                BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID,
                BUSINESS_IDENTITIES.VERIFIED_AT,
                BUSINESS_IDENTITIES.VERIFICATION_EVIDENCE_PURGED_AT,
            ).from(COMPANY_MERGE_CASES)
            .join(verified)
            .on(verified.ID.eq(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID))
            .join(source)
            .on(source.ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID))
            .join(BUSINESS_IDENTITIES)
            .on(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(COMPANY_MERGE_CASES.BUSINESS_NUMBER))
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .fetchOne()
            ?.toOverview()

    private fun Record.toOverview() =
        CompanyRegistrationDisputeOverviewReadModel(
            caseId = requireNotNull(get(COMPANY_MERGE_CASES.ID)),
            type = CompanyMergeCaseType.valueOf(requireNotNull(get(COMPANY_MERGE_CASES.TYPE))),
            status = CompanyMergeCaseStatus.valueOf(requireNotNull(get(COMPANY_MERGE_CASES.STATUS))),
            revision = requireNotNull(get(COMPANY_MERGE_CASES.REVISION)),
            businessNumber = requireNotNull(get(COMPANY_MERGE_CASES.BUSINESS_NUMBER)).trim(),
            initiatedByAccountId = requireNotNull(get(COMPANY_MERGE_CASES.INITIATED_BY_ACCOUNT_ID)),
            createdAt = requireNotNull(get(COMPANY_MERGE_CASES.CREATED_AT)),
            updatedAt = requireNotNull(get(COMPANY_MERGE_CASES.UPDATED_AT)),
            decisionDueAt = get(COMPANY_MERGE_CASES.DECISION_DUE_AT),
            reviewRequestedByAccountId = get(COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_ACCOUNT_ID),
            reviewRequestedAt = get(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT),
            reviewRequestMessage = get(COMPANY_MERGE_CASES.REVIEW_REQUEST_MESSAGE),
            rejectedByAccountId = get(COMPANY_MERGE_CASES.REJECTED_BY_ACCOUNT_ID),
            rejectionReason = get(COMPANY_MERGE_CASES.REJECTION_REASON),
            rejectedAt = get(COMPANY_MERGE_CASES.REJECTED_AT),
            appealDueAt = get(COMPANY_MERGE_CASES.APPEAL_DUE_AT),
            appealSubmittedByAccountId = get(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_BY_ACCOUNT_ID),
            appealSubmittedAt = get(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT),
            finalizedByAccountId = get(COMPANY_MERGE_CASES.FINALIZED_BY_ACCOUNT_ID),
            finalizedAt = get(COMPANY_MERGE_CASES.FINALIZED_AT),
            finalizedMemberCount = get(COMPANY_MERGE_CASES.FINALIZED_MEMBER_COUNT),
            cleanupStartedAt = get(COMPANY_MERGE_CASES.CLEANUP_STARTED_AT),
            cleanupCompletedAt = get(COMPANY_MERGE_CASES.CLEANUP_COMPLETED_AT),
            verifiedCompany =
                CompanyRegistrationDisputeCompanyReadModel(
                    requireNotNull(get(verified.ID)),
                    requireNotNull(get(verified.COMPANY_NAME)),
                    requireNotNull(get(verified.VERIFICATION_STATUS)),
                    get(verified.DELETED_AT),
                ),
            sourceCompany =
                CompanyRegistrationDisputeCompanyReadModel(
                    requireNotNull(get(source.ID)),
                    requireNotNull(get(source.COMPANY_NAME)),
                    requireNotNull(get(source.VERIFICATION_STATUS)),
                    get(source.DELETED_AT),
                ),
            identity =
                CompanyRegistrationDisputeBusinessIdentityReadModel(
                    requireNotNull(get(BUSINESS_IDENTITIES.STATUS)),
                    get(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID),
                    get(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID),
                    get(BUSINESS_IDENTITIES.VERIFIED_AT),
                    get(BUSINESS_IDENTITIES.VERIFICATION_EVIDENCE_PURGED_AT),
                ),
            verifiedDocumentVersionId = get(verified.VERIFIED_BY_DOCUMENT_VERSION_ID),
            verifiedCompanyEvidencePurgedAt = get(verified.VERIFICATION_EVIDENCE_PURGED_AT),
        )
}

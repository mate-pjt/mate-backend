package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** 잘못 인증된 회사의 활동 종료와 source identity 복구만 원자적으로 기록한다. */
@Component
internal class CompanyRegistrationDisputeCancellationWriter(
    private val dsl: DSLContext,
    private val invitations: CompanyMembershipInvitationPort,
) {
    fun cancel(
        case: CompanyMergeCasesRecord,
        expectedRevision: Long,
        now: OffsetDateTime,
    ) {
        val verifiedCompanyId = requireNotNull(case.verifiedCompanyId)
        val sourceCompanyId = requireNotNull(case.sourceCompanyId)
        val initiatorAccountId = requireNotNull(case.initiatedByAccountId)
        lockOwnedRows(case, verifiedCompanyId, sourceCompanyId)
        invitations.cancelPendingByCompany(verifiedCompanyId, initiatorAccountId, now)
        dsl
            .update(COMPANY_MEMBERSHIPS)
            .set(COMPANY_MEMBERSHIPS.STATUS, CompanyMembershipStatus.REMOVED.name)
            .set(COMPANY_MEMBERSHIPS.ENDED_AT, now)
            .set(COMPANY_MEMBERSHIPS.ENDED_BY_ACCOUNT_ID, initiatorAccountId)
            .set(COMPANY_MEMBERSHIPS.VERSION, COMPANY_MEMBERSHIPS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIPS.UPDATED_AT, now)
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(verifiedCompanyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .execute()
        val companyUpdated =
            dsl
                .update(COMPANIES)
                .set(COMPANIES.DELETED_AT, now)
                .set(COMPANIES.UPDATED_AT, now)
                .where(COMPANIES.ID.eq(verifiedCompanyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .execute()
        check(companyUpdated == 1) { "취소 대상 인증 회사를 종료할 수 없습니다." }
        val identityUpdated =
            dsl
                .update(BUSINESS_IDENTITIES)
                .set(BUSINESS_IDENTITIES.STATUS, "UNVERIFIED")
                .set(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID, null as Long?)
                .set(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID, sourceCompanyId)
                .set(BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID, null as UUID?)
                .set(BUSINESS_IDENTITIES.VERIFIED_AT, null as OffsetDateTime?)
                .set(BUSINESS_IDENTITIES.VERIFICATION_EVIDENCE_PURGED_AT, null as OffsetDateTime?)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, now)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(case.businessNumber))
                .and(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID.eq(verifiedCompanyId))
                .and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(sourceCompanyId))
                .execute()
        check(identityUpdated == 1) { "사업자번호를 source 회사로 복구할 수 없습니다." }
        val caseUpdated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.VERIFICATION_CANCELLED.name)
                .set(COMPANY_MERGE_CASES.REVISION, expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(case.id))
                .and(COMPANY_MERGE_CASES.REVISION.eq(expectedRevision))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.APPEAL_SUBMITTED.name))
                .execute()
        check(caseUpdated == 1) { "인증 취소 case 상태를 저장할 수 없습니다." }
    }

    /** 두 company와 case가 잠긴 뒤 identity -> membership -> invitation 순서를 고정한다. */
    private fun lockOwnedRows(
        case: CompanyMergeCasesRecord,
        verifiedCompanyId: Long,
        sourceCompanyId: Long,
    ) {
        val identity =
            dsl
                .select(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
                .from(BUSINESS_IDENTITIES)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(case.businessNumber))
                .and(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID.eq(verifiedCompanyId))
                .and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(sourceCompanyId))
                .forUpdate()
                .fetchOne()
        check(identity != null) { "복구할 사업자번호 identity가 없습니다." }
        dsl
            .select(COMPANY_MEMBERSHIPS.ID)
            .from(COMPANY_MEMBERSHIPS)
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(verifiedCompanyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .orderBy(COMPANY_MEMBERSHIPS.ID)
            .forUpdate()
            .fetch()
        dsl
            .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
            .from(COMPANY_MEMBERSHIP_INVITATIONS)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(verifiedCompanyId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .orderBy(COMPANY_MEMBERSHIP_INVITATIONS.ID)
            .forUpdate()
            .fetch()
    }
}

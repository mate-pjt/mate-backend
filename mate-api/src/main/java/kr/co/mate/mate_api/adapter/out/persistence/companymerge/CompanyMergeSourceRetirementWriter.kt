package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.OffsetDateTime

/** 원본 회사의 구성원과 초대를 종료하고 사업자번호 연결과 회사 정보를 정리한다. */
@Component
internal class CompanyMergeSourceRetirementWriter(
    private val dsl: DSLContext,
    private val invitations: CompanyMembershipInvitationPort,
) {
    fun retire(
        sourceCompanyId: Long,
        endedByAccountId: Long,
        now: OffsetDateTime,
    ) {
        invitations.cancelPendingByCompany(sourceCompanyId, endedByAccountId, now)
        dsl
            .update(COMPANY_MEMBERSHIPS)
            .set(COMPANY_MEMBERSHIPS.STATUS, CompanyMembershipStatus.REMOVED.name)
            .set(COMPANY_MEMBERSHIPS.ENDED_AT, now)
            .set(COMPANY_MEMBERSHIPS.ENDED_BY_ACCOUNT_ID, endedByAccountId)
            .set(COMPANY_MEMBERSHIPS.VERSION, COMPANY_MEMBERSHIPS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIPS.UPDATED_AT, now)
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .execute()
        dsl
            .update(BUSINESS_IDENTITIES)
            .set(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID, null as Long?)
            .set(BUSINESS_IDENTITIES.UPDATED_AT, now)
            .where(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(sourceCompanyId))
            .execute()
        val updated =
            dsl
                .update(COMPANIES)
                .set(COMPANIES.REPRESENTATIVE_NAME, null as String?)
                .set(COMPANIES.LOGO_URL, null as String?)
                .set(COMPANIES.ZIP_CODE, null as String?)
                .set(COMPANIES.BASE_ADDRESS, null as String?)
                .set(COMPANIES.DETAIL_ADDRESS, null as String?)
                .set(COMPANIES.EMPLOYEE_SCALE, null as String?)
                .set(COMPANIES.ESTABLISHED_YEAR, null as Int?)
                .set(COMPANIES.OPENING_DATE, null as LocalDate?)
                .set(COMPANIES.WEBSITE, null as String?)
                .set(COMPANIES.PHONE, null as String?)
                .set(COMPANIES.REGION_ID, null as Long?)
                .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, null as String?)
                .set(COMPANIES.DELETED_AT, now)
                .set(COMPANIES.UPDATED_AT, now)
                .where(COMPANIES.ID.eq(sourceCompanyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .execute()
        check(updated == 1) { "회사 합치기 source 회사를 종료할 수 없습니다." }
    }

    /** company와 case가 잠긴 뒤 identity -> membership -> invitation 순서로 하위 행을 잠근다. */
    fun lockOwnedRows(sourceCompanyId: Long) {
        dsl
            .select(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
            .from(BUSINESS_IDENTITIES)
            .where(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(sourceCompanyId))
            .orderBy(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
            .forUpdate()
            .fetch()
        dsl
            .select(COMPANY_MEMBERSHIPS.ID)
            .from(COMPANY_MEMBERSHIPS)
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .orderBy(COMPANY_MEMBERSHIPS.ID)
            .forUpdate()
            .fetch()
        dsl
            .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
            .from(COMPANY_MEMBERSHIP_INVITATIONS)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq(CompanyMembershipInvitationStatus.PENDING.name))
            .orderBy(COMPANY_MEMBERSHIP_INVITATIONS.ID)
            .forUpdate()
            .fetch()
    }
}

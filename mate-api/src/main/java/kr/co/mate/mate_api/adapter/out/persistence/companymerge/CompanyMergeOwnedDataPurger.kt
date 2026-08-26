package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_HANDOFFS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.UNVERIFIED_COMPANY_REGISTRATION_REQUESTS
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 승인된 회사 소유 테이블만 FK 자식부터 지우며 외부 수집 원문과 합치기 이력은 건드리지 않는다. */
@Component
class CompanyMergeOwnedDataPurger(
    private val dsl: DSLContext,
) {
    fun purge(sourceCompanyId: Long) {
        purgeProfile(sourceCompanyId)
        purgeMembershipRequests(sourceCompanyId)
        purgeInvitations(sourceCompanyId)
    }

    private fun purgeProfile(sourceCompanyId: Long) {
        dsl
            .deleteFrom(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID.eq(sourceCompanyId))
            .execute()

        val capabilityIds =
            dsl
                .select(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID)
                .from(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
                .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(sourceCompanyId))
        dsl
            .deleteFrom(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.CAPABILITY_ENTRY_ID.`in`(capabilityIds))
            .execute()
        dsl
            .deleteFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(sourceCompanyId))
            .execute()

        val certificationIds =
            dsl
                .select(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID)
                .from(COMPANY_PUBLIC_CERTIFICATION_VALUES)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(sourceCompanyId))
        dsl
            .deleteFrom(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES)
            .where(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CERTIFICATION_VALUE_ID.`in`(certificationIds))
            .execute()
        dsl
            .deleteFrom(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(sourceCompanyId))
            .execute()

        dsl
            .deleteFrom(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES)
            .where(COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
            .where(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
            .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_INDUSTRY_PROVENANCES)
            .where(COMPANY_INDUSTRY_PROVENANCES.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_INDUSTRY_HISTORY)
            .where(COMPANY_INDUSTRY_HISTORY.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_INDUSTRIES)
            .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
            .where(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(COMPANY_INDUSTRY_PROJECTION_STATES)
            .where(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID.eq(sourceCompanyId))
            .execute()
    }

    private fun purgeMembershipRequests(sourceCompanyId: Long) {
        val requestIds =
            dsl
                .select(COMPANY_MEMBERSHIP_REQUESTS.ID)
                .from(COMPANY_MEMBERSHIP_REQUESTS)
                .where(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID.eq(sourceCompanyId))
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS)
            .where(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.REQUEST_ID.`in`(requestIds))
            .execute()
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_REQUESTS)
            .where(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID.eq(sourceCompanyId))
            .execute()
        dsl
            .deleteFrom(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS)
            .where(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.COMPANY_ID.eq(sourceCompanyId))
            .execute()
    }

    private fun purgeInvitations(sourceCompanyId: Long) {
        val invitationIds =
            dsl
                .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                .from(COMPANY_MEMBERSHIP_INVITATIONS)
                .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(sourceCompanyId))
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS)
            .where(COMPANY_MEMBERSHIP_INVITATION_HANDOFFS.INVITATION_ID.`in`(invitationIds))
            .execute()
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES)
            .where(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES.INVITATION_ID.`in`(invitationIds))
            .execute()
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS)
            .where(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS.INVITATION_ID.`in`(invitationIds))
            .execute()
        dsl
            .deleteFrom(COMPANY_MEMBERSHIP_INVITATIONS)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(sourceCompanyId))
            .execute()
    }
}

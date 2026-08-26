package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.FindCompanyRegistrationConflictQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.VerifiedCompanyRegistrationQueryPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 활성 미인증 회사와 요청자의 현재 소속·문서관리 권한 사실만 읽는 jOOQ adapter다. */
@Repository
class CompanyRegistrationConflictQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyRegistrationConflictQueryPort,
    VerifiedCompanyRegistrationQueryPort {
    override fun exists(businessNumber: BusinessNumber): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BUSINESS_IDENTITIES)
                .join(COMPANIES)
                .on(COMPANIES.ID.eq(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID))
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber.value))
                .and(BUSINESS_IDENTITIES.STATUS.eq("VERIFIED"))
                .and(COMPANIES.VERIFICATION_STATUS.eq("VERIFIED"))
                .and(COMPANIES.DELETED_AT.isNull),
        )

    override fun find(query: FindCompanyRegistrationConflictQuery): CompanyRegistrationConflictReadModel? {
        val company =
            dsl
                .select(COMPANIES.ID, COMPANIES.COMPANY_NAME)
                .from(BUSINESS_IDENTITIES)
                .join(COMPANIES)
                .on(COMPANIES.ID.eq(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID))
                .and(COMPANIES.BUSINESS_NUMBER.eq(BUSINESS_IDENTITIES.BUSINESS_NUMBER))
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(query.businessNumber.value))
                .and(COMPANIES.VERIFICATION_STATUS.eq("UNVERIFIED"))
                .and(COMPANIES.DELETED_AT.isNull)
                .fetchOne() ?: return null
        val membership =
            dsl
                .select(COMPANY_MEMBERSHIPS.ID, COMPANY_MEMBERSHIPS.COMPANY_ID)
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(query.accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .fetchOne()
        val membershipId = membership?.get(COMPANY_MEMBERSHIPS.ID)
        val canManageVerification =
            membershipId != null &&
                dsl.fetchExists(
                    dsl
                        .selectOne()
                        .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                        .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(membershipId))
                        .and(
                            COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(
                                CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
                            ),
                        ),
                )
        return CompanyRegistrationConflictReadModel(
            existingCompanyId = requireNotNull(company[COMPANIES.ID]),
            existingCompanyName = requireNotNull(company[COMPANIES.COMPANY_NAME]),
            activeMembershipCompanyId = membership?.get(COMPANY_MEMBERSHIPS.COMPANY_ID),
            canManageVerification = canManageVerification,
        )
    }
}

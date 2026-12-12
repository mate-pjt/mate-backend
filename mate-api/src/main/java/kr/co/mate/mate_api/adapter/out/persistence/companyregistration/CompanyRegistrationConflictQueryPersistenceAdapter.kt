package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPermissionSql
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.CurrentCompanyRegistrationContextQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CurrentCompanyRegistrationContextReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.FindCompanyRegistrationConflictQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.VerifiedCompanyRegistrationQueryPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 활성 미인증 회사와 요청자의 현재 소속·문서관리 권한 사실만 읽는 jOOQ adapter다. */
@Repository
class CompanyRegistrationConflictQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyRegistrationConflictQueryPort,
    CurrentCompanyRegistrationContextQueryPort,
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
                .select(COMPANY_MEMBERSHIPS.COMPANY_ID)
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(query.accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .fetchOne()
        val canManageVerification =
            membership != null &&
                dsl.fetchExists(
                    dsl
                        .selectOne()
                        .from(COMPANIES)
                        .where(COMPANIES.ID.eq(company[COMPANIES.ID]))
                        .and(
                            CompanyMembershipPermissionSql.exists(
                                COMPANIES.ID,
                                query.accountId,
                                CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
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

    /** 현재 이용 중인 회사 한 건과 그 회사에서 부여받은 증명서 관리 권한만 반환한다. */
    override fun find(accountId: Long): CurrentCompanyRegistrationContextReadModel? {
        val membership =
            dsl
                .select(
                    COMPANIES.ID,
                    COMPANIES.COMPANY_NAME,
                    COMPANIES.BUSINESS_NUMBER,
                    COMPANIES.VERIFICATION_STATUS,
                ).from(COMPANY_MEMBERSHIPS)
                .join(COMPANIES)
                .on(COMPANIES.ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANIES.DELETED_AT.isNull)
                .fetchOne() ?: return null
        val canManageVerification =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(COMPANIES)
                    .where(COMPANIES.ID.eq(membership[COMPANIES.ID]))
                    .and(
                        CompanyMembershipPermissionSql.exists(
                            COMPANIES.ID,
                            accountId,
                            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
                        ),
                    ),
            )
        val companyId = requireNotNull(membership[COMPANIES.ID]) { "현재 회사 ID가 없습니다." }
        return CurrentCompanyRegistrationContextReadModel(
            companyId = companyId,
            hasRegistrationHistory = dsl.hasRegistrationHistory(companyId),
            companyName = requireNotNull(membership[COMPANIES.COMPANY_NAME]) { "현재 회사명이 없습니다." },
            businessNumber = BusinessNumber.of(membership[COMPANIES.BUSINESS_NUMBER]),
            verificationStatus =
                CompanyVerificationStatus.valueOf(
                    requireNotNull(membership[COMPANIES.VERIFICATION_STATUS]) { "현재 회사 인증 상태가 없습니다." },
                ),
            canManageVerification = canManageVerification,
        )
    }
}

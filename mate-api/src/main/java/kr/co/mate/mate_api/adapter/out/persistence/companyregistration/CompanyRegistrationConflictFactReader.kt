package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 등록 transaction 안에서 충돌 경로 결정에 필요한 현재 소속 사실만 읽는다. */
@Component
class CompanyRegistrationConflictFactReader {
    fun findActiveMembershipCompanyId(
        tx: DSLContext,
        accountId: Long,
    ): Long? =
        tx
            .select(COMPANY_MEMBERSHIPS.COMPANY_ID)
            .from(COMPANY_MEMBERSHIPS)
            .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .fetchOne(COMPANY_MEMBERSHIPS.COMPANY_ID)
}

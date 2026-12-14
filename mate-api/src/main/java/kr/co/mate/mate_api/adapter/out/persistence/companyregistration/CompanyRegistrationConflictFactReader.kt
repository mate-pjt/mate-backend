package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_REQUESTS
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

/** 인증 근거를 삭제해도 영구 정리 전에는 등록 결과가 회사 ID와 당시 번호를 함께 참조한다. */
internal fun DSLContext.hasRegistrationHistory(companyId: Long): Boolean =
    fetchExists(COMPANY_REGISTRATION_REQUESTS, COMPANY_REGISTRATION_REQUESTS.COMPANY_ID.eq(companyId))

package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import org.jooq.DSLContext

/**
 * 사업자번호를 지금 쓰고 있는 회사가 있는지 확인한다.
 * 마지막 구성원이 탈퇴해 닫힌 회사는 자료만 보존하므로 같은 번호의 새 등록을 막지 않는다.
 *
 * @param businessNumber 하이픈 없는 사업자번호
 * @return 닫히지 않은 회사가 있으면 true
 */
internal fun DSLContext.hasActiveCompany(businessNumber: String): Boolean =
    fetchExists(
        selectOne()
            .from(COMPANIES)
            .where(COMPANIES.BUSINESS_NUMBER.eq(businessNumber))
            .and(COMPANIES.DELETED_AT.isNull),
    )

package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionTargetPort
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 활성 소속이 있는 active company 전체를 bounded keyset으로 읽는 jOOQ adapter다. */
@Repository
class CompanyProfileReportProjectionTargetPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileReportProjectionTargetPort {
    override fun findActiveRegisteredCompanyIds(
        afterCompanyId: Long,
        upperBoundCompanyId: Long,
        limit: Int,
    ): List<Long> =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.gt(afterCompanyId))
            .and(COMPANIES.ID.le(upperBoundCompanyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .and(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(COMPANY_MEMBERSHIPS)
                        .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(COMPANIES.ID))
                        .and(COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE")),
                ),
            ).orderBy(COMPANIES.ID)
            .limit(limit)
            .fetch(COMPANIES.ID)
            .filterNotNull()
}

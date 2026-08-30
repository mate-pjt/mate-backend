package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunTargetPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 관리자 조회를 만들거나 결과를 반영하는 동안 회사 번호가 바뀌지 않도록 회사 행을 잠근다. */
@Repository
class CompanyProfileEnrichmentRunTargetPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileEnrichmentRunTargetPort {
    override fun lockBusinessNumber(companyId: Long): BusinessNumber? =
        dsl
            .select(COMPANIES.BUSINESS_NUMBER)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne(COMPANIES.BUSINESS_NUMBER)
            ?.trim()
            ?.let(::BusinessNumber)
}

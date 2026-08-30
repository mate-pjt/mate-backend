package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 회사나 연결의 현재 번호 대신 조회를 시작할 때 run에 저장한 번호를 읽는다. */
@Repository
class CompanyProfileEnrichmentTargetBusinessNumberPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileEnrichmentTargetBusinessNumberPort {
    override fun findFor(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentTargetBusinessNumber? {
        val value =
            dsl
                .select(COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER)
                .from(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(claim.runId))
                .fetchOne(COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER)
        return value?.trim()?.let(::CompanyProfileEnrichmentTargetBusinessNumber)
    }
}

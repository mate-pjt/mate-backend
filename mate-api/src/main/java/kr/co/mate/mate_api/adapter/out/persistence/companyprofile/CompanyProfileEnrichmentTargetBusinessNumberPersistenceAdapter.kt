package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** signup connection 또는 active company에서 외부 조회용 사업자번호만 exact 조회한다. */
@Repository
class CompanyProfileEnrichmentTargetBusinessNumberPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileEnrichmentTargetBusinessNumberPort {
    override fun findFor(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentTargetBusinessNumber? {
        val value =
            when (claim.triggerType) {
                CompanyProfileEnrichmentTriggerType.SIGNUP ->
                    dsl
                        .select(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
                        .from(ACCOUNT_BUSINESS_CONNECTIONS)
                        .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(requireNotNull(claim.accountBusinessConnectionId)))
                        .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq("ACTIVE"))
                        .fetchOne(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)

                CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH ->
                    dsl
                        .select(COMPANIES.BUSINESS_NUMBER)
                        .from(COMPANIES)
                        .where(COMPANIES.ID.eq(requireNotNull(claim.companyId)))
                        .and(COMPANIES.DELETED_AT.isNull)
                        .fetchOne(COMPANIES.BUSINESS_NUMBER)
            }
        return value?.trim()?.let(::CompanyProfileEnrichmentTargetBusinessNumber)
    }
}

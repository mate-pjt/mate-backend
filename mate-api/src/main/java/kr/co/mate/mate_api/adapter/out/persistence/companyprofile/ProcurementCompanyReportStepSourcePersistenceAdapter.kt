package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourceResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 최신 PROCESSED G2B report에서 exact business-number 회사와 인증 shape를 확인한다. */
@Repository
class ProcurementCompanyReportStepSourcePersistenceAdapter(
    private val dsl: DSLContext,
) : ProcurementCompanyReportStepSourcePort {
    override fun find(claim: CompanyProfileEnrichmentStepClaim): ProcurementCompanyReportStepSourceResult {
        val snapshotId =
            dsl
                .select(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID)
                .from(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SOURCE.eq(REPORT_SOURCE))
                .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(AUTHORITATIVE_STATUS))
                .orderBy(
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE.desc(),
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT.desc(),
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.desc(),
                ).limit(1)
                .fetchOne(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID)
                ?: return ProcurementCompanyReportStepSourceResult.NoAuthoritativeSnapshot
        val businessNumber =
            when (claim.triggerType) {
                CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH ->
                    dsl
                        .select(COMPANIES.BUSINESS_NUMBER)
                        .from(COMPANIES)
                        .where(COMPANIES.ID.eq(claim.companyId))
                        .and(COMPANIES.DELETED_AT.isNull)
                        .fetchOne(COMPANIES.BUSINESS_NUMBER)

                CompanyProfileEnrichmentTriggerType.SIGNUP ->
                    dsl
                        .select(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
                        .from(ACCOUNT_BUSINESS_CONNECTIONS)
                        .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(claim.accountBusinessConnectionId))
                        .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq("ACTIVE"))
                        .fetchOne(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
            } ?: return ProcurementCompanyReportStepSourceResult.ExactCompanyAbsent
        val reportCompanyId =
            dsl
                .select(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID)
                .from(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                .where(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER.eq(businessNumber))
                .fetchOne(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID)
                ?: return ProcurementCompanyReportStepSourceResult.ExactCompanyAbsent
        val certificationTypes =
            dsl
                .select(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE)
                .from(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
                .where(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID.eq(reportCompanyId))
                .limit(EXPECTED_CERTIFICATION_TYPES.size + 1)
                .fetch(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE)
                .filterNotNull()
                .toSet()
        if (certificationTypes != EXPECTED_CERTIFICATION_TYPES) {
            return ProcurementCompanyReportStepSourceResult.InvalidSchema(CERTIFICATION_SHAPE_FAILURE)
        }
        return ProcurementCompanyReportStepSourceResult.Usable(snapshotId)
    }

    private companion object {
        const val REPORT_SOURCE = "G2B_REPORT"
        const val AUTHORITATIVE_STATUS = "PROCESSED"
        const val CERTIFICATION_SHAPE_FAILURE = "REPORT_CERTIFICATION_SHAPE_INVALID"
        val EXPECTED_CERTIFICATION_TYPES = setOf("WOMEN_OWNED", "DISABLED_OWNED", "SOCIAL_ENTERPRISE")
    }
}

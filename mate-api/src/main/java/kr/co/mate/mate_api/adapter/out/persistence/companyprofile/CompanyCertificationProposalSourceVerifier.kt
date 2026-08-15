package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** certification proposal source의 authoritative snapshot·exact company·observation 소속을 read-only 검증한다. */
@Component
class CompanyCertificationProposalSourceVerifier(
    private val dsl: DSLContext,
) {
    fun verify(
        companyId: Long,
        snapshotId: UUID,
        item: LockedCompanyProfileProposalItem,
        type: ProcurementCompanyCertificationType,
    ): LocalDate {
        val snapshotDate =
            dsl
                .select(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE)
                .from(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(PROCESSED))
                .fetchOne(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE) ?: persistenceError()
        if (item.action == CompanyProfileChangeAction.REMOVE) {
            if (item.sourceCertificationObservationId != null || hasCertificationCandidate(companyId, snapshotId, type)) {
                persistenceError()
            }
            return snapshotDate
        }
        val observationId = item.sourceCertificationObservationId ?: persistenceError()
        val source =
            dsl
                .select(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS)
                .from(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
                .join(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                .on(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID.eq(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID))
                .join(COMPANIES)
                .on(COMPANIES.BUSINESS_NUMBER.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER))
                .where(COMPANIES.ID.eq(companyId))
                .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.ID.eq(observationId))
                .and(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE.eq(type.name))
                .fetchOne(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS)
        if (source != item.afterCertificationStatus?.name) persistenceError()
        return snapshotDate
    }

    private fun hasCertificationCandidate(
        companyId: Long,
        snapshotId: UUID,
        type: ProcurementCompanyCertificationType,
    ): Boolean =
        dsl
            .selectOne()
            .from(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
            .join(PROCUREMENT_COMPANY_REPORT_COMPANIES)
            .on(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID.eq(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID))
            .join(COMPANIES)
            .on(COMPANIES.BUSINESS_NUMBER.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER))
            .where(COMPANIES.ID.eq(companyId))
            .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
            .and(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE.eq(type.name))
            .fetchOne() != null

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "certification proposal source 소속이 올바르지 않습니다.")

    private companion object {
        const val PROCESSED = "PROCESSED"
    }
}

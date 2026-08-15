package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** capability proposal source의 authoritative snapshot·exact company·observation 소속을 read-only 검증한다. */
@Component
class CompanyCapabilityProposalSourceVerifier(
    private val dsl: DSLContext,
) {
    fun verify(
        companyId: Long,
        snapshotId: UUID,
        item: LockedCompanyProfileProposalItem,
        industryId: Long,
        normalizedName: String,
    ): CompanyCapabilityProposalSourceEvidence {
        val snapshotDate =
            dsl
                .select(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE)
                .from(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq("PROCESSED"))
                .fetchOne(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE) ?: persistenceError()
        if (item.action == CompanyProfileChangeAction.REMOVE) {
            if (item.sourceCapabilityObservationId != null ||
                hasUsableCapabilityCandidate(companyId, snapshotId, industryId, normalizedName)
            ) {
                persistenceError()
            }
            return CompanyCapabilityProposalSourceEvidence(snapshotDate, null)
        }
        val observationId = item.sourceCapabilityObservationId ?: persistenceError()
        val source =
            dsl
                .select(
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME,
                ).from(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
                .join(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                .on(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID.eq(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID))
                .join(COMPANIES)
                .on(COMPANIES.BUSINESS_NUMBER.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER))
                .where(COMPANIES.ID.eq(companyId))
                .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ID.eq(observationId))
                .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID.eq(industryId))
                .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME.eq(normalizedName))
                .fetchOne() ?: persistenceError()
        val amount = source[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW]?.toBigDecimal()
        if (amount?.compareTo(item.afterAmountKrw) != 0 ||
            source[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE] != item.afterRepresentativeLicense
        ) {
            persistenceError()
        }
        return CompanyCapabilityProposalSourceEvidence(
            snapshotDate,
            source[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME],
        )
    }

    private fun hasUsableCapabilityCandidate(
        companyId: Long,
        snapshotId: UUID,
        industryId: Long,
        normalizedName: String,
    ): Boolean =
        dsl
            .selectOne()
            .from(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
            .join(PROCUREMENT_COMPANY_REPORT_COMPANIES)
            .on(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID.eq(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID))
            .join(COMPANIES)
            .on(COMPANIES.BUSINESS_NUMBER.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER))
            .where(COMPANIES.ID.eq(companyId))
            .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
            .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID.eq(industryId))
            .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME.eq(normalizedName))
            .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW.isNotNull)
            .fetchOne() != null

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "capability proposal source 소속이 올바르지 않습니다.")
}

data class CompanyCapabilityProposalSourceEvidence(
    val snapshotDate: LocalDate,
    val displaySubcategoryName: String?,
)

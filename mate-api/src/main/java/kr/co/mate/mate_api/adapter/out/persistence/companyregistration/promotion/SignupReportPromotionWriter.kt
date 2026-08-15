package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProfileCapabilityEffectivePersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProfileCertificationEffectivePersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.ProcurementCompanyReportProjectionSourcePersistenceAdapter
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourceResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** G2B step에 고정된 authoritative snapshot만 AUTO_INITIAL profile로 승격한다. */
@Component
class SignupReportPromotionWriter(
    private val sourceAdapter: ProcurementCompanyReportProjectionSourcePersistenceAdapter,
    private val capabilityAdapter: CompanyProfileCapabilityEffectivePersistenceAdapter,
    private val certificationAdapter: CompanyProfileCertificationEffectivePersistenceAdapter,
) {
    /** SUCCESS step에 고정된 snapshot의 capability·certification만 빈 회사 profile에 초기 반영한다. */
    fun promote(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        businessNumber: String,
        now: OffsetDateTime,
    ) {
        val reportStep = run.step(CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT)
        if (reportStep.status != CompanyProfileEnrichmentStepStatus.SUCCESS) return
        val snapshotId = reportStep.reportSnapshotId ?: persistenceError("성공한 G2B step의 snapshot 근거가 없습니다.")
        val source =
            when (val loaded = sourceAdapter.load(tx, snapshotId, businessNumber)) {
                is ProcurementCompanyReportProjectionSourceResult.Authoritative -> loaded
                ProcurementCompanyReportProjectionSourceResult.CompanyNotFound,
                ProcurementCompanyReportProjectionSourceResult.NotAuthoritative,
                -> persistenceError("가입 G2B snapshot 근거를 확정할 수 없습니다.")
            }
        if (source.certifications.size != EXPECTED_CERTIFICATIONS) {
            persistenceError("가입 G2B 인증 관측 집합이 올바르지 않습니다.")
        }
        source.capabilities.forEach { capabilityAdapter.insertInitial(tx, companyId, it, now) }
        source.certifications.forEach { certificationAdapter.insertInitial(tx, companyId, it, now) }
        val cursorInserted =
            tx
                .insertInto(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID, companyId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE, "G2B_REPORT")
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_ID, source.snapshotId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_DATE, source.snapshotDate)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_PROCESSED_AT, source.processedAt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.VERSION, 1L)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.CREATED_AT, now)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.UPDATED_AT, now)
                .execute()
        if (cursorInserted != 1) persistenceError("가입 G2B projection cursor를 생성할 수 없습니다.")
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val EXPECTED_CERTIFICATIONS = 3
    }
}

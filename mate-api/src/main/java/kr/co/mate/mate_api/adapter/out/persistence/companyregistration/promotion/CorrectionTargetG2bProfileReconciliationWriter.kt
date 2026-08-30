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

/** 번호 정정 뒤 확인된 조달청 보고서만 현재 회사의 자동 공사역량과 기업인증에 다시 반영한다. */
@Component
class CorrectionTargetG2bProfileReconciliationWriter(
    private val sourceAdapter: ProcurementCompanyReportProjectionSourcePersistenceAdapter,
    private val capabilityAdapter: CompanyProfileCapabilityEffectivePersistenceAdapter,
    private val certificationAdapter: CompanyProfileCertificationEffectivePersistenceAdapter,
) {
    fun reconcile(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        target: VerifiedCorrectionTargetBusinessNumber,
        now: OffsetDateTime,
    ): CorrectionTargetG2bProfileReconciliationResult {
        if (run.businessNumber != target.businessNumber) {
            persistenceError("정정 대상 번호와 조달청 보고서 수집 작업이 일치하지 않습니다.")
        }
        val step = run.step(CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT)
        if (step.status != CompanyProfileEnrichmentStepStatus.SUCCESS) {
            return CorrectionTargetG2bProfileReconciliationResult.EMPTY
        }
        val snapshotId = step.reportSnapshotId ?: persistenceError("성공한 조달청 보고서 조회에 근거 자료가 없습니다.")
        val source =
            when (val loaded = sourceAdapter.load(tx, snapshotId, target.businessNumber.value)) {
                is ProcurementCompanyReportProjectionSourceResult.Authoritative -> loaded
                ProcurementCompanyReportProjectionSourceResult.CompanyNotFound,
                ProcurementCompanyReportProjectionSourceResult.NotAuthoritative,
                -> persistenceError("정정 대상 조달청 보고서 근거를 확정할 수 없습니다.")
            }
        if (source.certifications.size != EXPECTED_CERTIFICATIONS) {
            persistenceError("정정 대상 기업인증 관측 집합이 올바르지 않습니다.")
        }

        // 먼저 보고서의 공사역량과 기업인증을 정해진 순서로 확인해 닫힌 자동값만 다시 연다.
        // 마지막에는 같은 보고서를 다시 요청해도 새 이력이 생기지 않도록 처리 위치를 남긴다.
        val capabilityChanges =
            source.capabilities.count {
                capabilityAdapter.reconcileAutomaticCorrectionTarget(tx, companyId, it, now)
            }
        val certificationChanges =
            source.certifications.count {
                certificationAdapter.reconcileAutomaticCorrectionTarget(tx, companyId, it, now)
            }
        saveCursor(tx, companyId, source, now)
        return CorrectionTargetG2bProfileReconciliationResult(capabilityChanges, certificationChanges)
    }

    private fun saveCursor(
        tx: DSLContext,
        companyId: Long,
        source: ProcurementCompanyReportProjectionSourceResult.Authoritative,
        now: OffsetDateTime,
    ) {
        val inserted =
            tx
                .insertInto(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID, companyId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE, G2B_REPORT)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_ID, source.snapshotId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_DATE, source.snapshotDate)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_PROCESSED_AT, source.processedAt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.VERSION, 1L)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.CREATED_AT, now)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.UPDATED_AT, now)
                .onConflictDoNothing()
                .execute()
        if (inserted == 0) {
            val exact =
                tx.fetchExists(
                    tx
                        .selectOne()
                        .from(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                        .where(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID.eq(companyId))
                        .and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE.eq(G2B_REPORT))
                        .and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_ID.eq(source.snapshotId)),
                )
            if (!exact) persistenceError("회사 보고서 처리 위치가 다른 자료를 가리킵니다.")
        }
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val EXPECTED_CERTIFICATIONS = 3
        const val G2B_REPORT = "G2B_REPORT"
    }
}

data class CorrectionTargetG2bProfileReconciliationResult(
    val capabilityChanges: Int,
    val certificationChanges: Int,
) {
    companion object {
        val EMPTY = CorrectionTargetG2bProfileReconciliationResult(0, 0)
    }
}

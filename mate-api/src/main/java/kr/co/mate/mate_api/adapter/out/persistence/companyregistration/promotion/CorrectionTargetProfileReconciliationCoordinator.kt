package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 잠긴 가입 자료를 확인한 뒤 번호 정정 대상 회사의 자동 공개정보를 다시 구성하는 순서만 조정한다. */
@Component
class CorrectionTargetProfileReconciliationCoordinator(
    private val industryWriter: CorrectionTargetIndustryReconciliationWriter,
    private val reportWriter: CorrectionTargetG2bProfileReconciliationWriter,
    private val performanceWriter: SignupPerformanceAttachmentWriter,
) {
    fun reconcile(
        tx: DSLContext,
        locked: LockedCompanyRegistrationProfilePromotion,
        target: VerifiedCorrectionTargetBusinessNumber,
        companyId: Long,
        now: OffsetDateTime,
    ): CorrectionTargetProfileReconciliationResult {
        val run = locked.requireExactTargetRun(target)

        // 먼저 나라장터 업종을 구성하고 조달청 보고서 값을 반영한 뒤, 같은 번호의 공사실적을 연결한다.
        val industries = industryWriter.reconcile(tx, run, companyId, now)
        val report = reportWriter.reconcile(tx, run, companyId, target, now)
        val attachedPerformances = performanceWriter.attachForCorrection(tx, run, companyId, target)
        return CorrectionTargetProfileReconciliationResult(industries, report, attachedPerformances)
    }
}

data class CorrectionTargetProfileReconciliationResult(
    val industries: CorrectionTargetIndustryReconciliationResult,
    val report: CorrectionTargetG2bProfileReconciliationResult,
    val attachedPerformances: Int,
)

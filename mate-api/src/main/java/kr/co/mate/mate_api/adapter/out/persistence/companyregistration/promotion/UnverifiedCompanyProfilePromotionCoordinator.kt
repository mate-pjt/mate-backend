package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.SignupProfileRunTransactionSupport
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.ResolvedRegistrationIndustries
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** 미인증 등록이 완료된 가입 수집값을 새 회사 profile로 옮기는 순서만 조정한다. */
@Component
class UnverifiedCompanyProfilePromotionCoordinator(
    private val runSupport: SignupProfileRunTransactionSupport,
    private val industryWriter: SignupIndustryPromotionWriter,
    private val reportWriter: SignupReportPromotionWriter,
    private val performanceWriter: SignupPerformanceAttachmentWriter,
) {
    /** 요청자 connection의 SIGNUP run과 세 terminal step을 잠그고 등록 가능 상태를 다시 확인한다. */
    fun lockReadyRun(
        tx: DSLContext,
        connectionId: UUID,
        accountId: Long,
    ): LockedSignupProfileRun? {
        val run = runSupport.lock(tx, connectionId) ?: return null
        return run.takeIf { it.requestedByAccountId == accountId && it.readyForRegistration }
    }

    /** 성공한 source family만 옮기며 NO_DATA·PERMANENT_FAILURE step은 그대로 건너뛴다. */
    fun promote(
        tx: DSLContext,
        run: LockedSignupProfileRun,
        companyId: Long,
        businessNumber: String,
        now: OffsetDateTime,
        selected: ResolvedRegistrationIndustries? = null,
    ) {
        if (selected == null) {
            industryWriter.promoteSourceBacked(tx, run, companyId, now)
        } else {
            industryWriter.promote(tx, run, run.requestedByAccountId, companyId, selected.primaryId, now, selected.ids)
        }
        reportWriter.promote(tx, run, companyId, businessNumber, now)
        performanceWriter.attach(tx, run, companyId, businessNumber)
    }
}

package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.SignupProfileRunTransactionSupport
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 등록 callback 안에서 SIGNUP readiness와 세 profile family 승격 순서만 조정한다. */
@Component
class CompanyRegistrationProfilePromotionCoordinator(
    private val runSupport: SignupProfileRunTransactionSupport,
    private val industryWriter: SignupIndustryPromotionWriter,
    private val reportWriter: SignupReportPromotionWriter,
    private val performanceWriter: SignupPerformanceAttachmentWriter,
) {
    /** uploader의 완료 run과 competing connection run을 고정 순서로 잠근다. */
    fun lockAndValidate(
        tx: DSLContext,
        uploaderConnectionId: UUID?,
        uploaderAccountId: Long,
        competingConnectionIds: List<UUID>,
    ): LockedCompanyRegistrationProfilePromotion? {
        val connectionId = uploaderConnectionId ?: return null
        val uploaderRun = runSupport.lock(tx, connectionId) ?: return null
        if (uploaderRun.requestedByAccountId != uploaderAccountId || !uploaderRun.readyForRegistration) return null
        val competingRuns =
            competingConnectionIds.sorted().map { competingId ->
                runSupport.lock(tx, competingId) ?: persistenceError("경쟁 connection의 가입 프로필 보강 run이 없습니다.")
            }
        return LockedCompanyRegistrationProfilePromotion(uploaderRun, competingRuns)
    }

    /** 기존 미인증 회사를 인증할 때 종료할 ACTIVE connection의 가입 수집 작업만 잠근다. */
    fun lockForConversion(
        tx: DSLContext,
        connectionIds: List<UUID>,
    ): List<LockedSignupProfileRun> =
        connectionIds.sorted().map { connectionId ->
            runSupport.lock(tx, connectionId) ?: persistenceError("종료할 connection의 가입 프로필 수집 run이 없습니다.")
        }

    /** 새 회사의 profile을 승격한 뒤 competing active run만 취소한다. */
    fun promote(
        tx: DSLContext,
        locked: LockedCompanyRegistrationProfilePromotion,
        accountId: Long,
        companyId: Long,
        businessNumber: String,
        primaryIndustryId: Long,
        now: OffsetDateTime,
        selectedIndustryIds: Set<Long>? = null,
    ) {
        industryWriter.promote(tx, locked.uploaderRun, accountId, companyId, primaryIndustryId, now, selectedIndustryIds)
        reportWriter.promote(tx, locked.uploaderRun, companyId, businessNumber, now)
        performanceWriter.attach(tx, locked.uploaderRun, companyId, businessNumber)
        locked.competingRuns.forEach { runSupport.cancelActive(tx, it, now) }
    }

    /** 기존 회사에 다시 옮길 값은 없으므로 잠근 가입 수집 작업만 취소한다. */
    fun cancelForConversion(
        tx: DSLContext,
        runs: List<LockedSignupProfileRun>,
        now: OffsetDateTime,
    ) {
        runs.forEach { runSupport.cancelActive(tx, it, now) }
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

/** 등록 transaction이 잠근 uploader source와 competing run 집합이다. */
data class LockedCompanyRegistrationProfilePromotion(
    val uploaderRun: LockedSignupProfileRun,
    val competingRuns: List<LockedSignupProfileRun>,
)

package kr.co.mate.mate_api.application.service.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditAction
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

data class AdminAuditSafeProjection(
    val safeSummary: String,
    val errorCode: String?,
)

/** 승인된 action/result/reason만 고정된 안전 문구와 코드로 변환한다. */
@Component
class AdminAuditEventSafePolicy {
    fun project(
        action: AdminAuditAction,
        result: AdminAuditResult,
        failureReason: AdminAuditFailureReason?,
    ): AdminAuditSafeProjection {
        if ((result == AdminAuditResult.FAILED) != (failureReason != null)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "감사 결과와 실패 reason이 일치하지 않습니다.")
        }
        val subject =
            when (action) {
                AdminAuditAction.RECOLLECT_PURCHASE_ITEMS -> "구매품목 수동 재수집"
                AdminAuditAction.RECOLLECT_BASE_AMOUNT -> "기초금액 수동 재수집"
                AdminAuditAction.RECOLLECT_A_VALUE -> "A값 수동 재수집"
            }
        val summary =
            when (result) {
                AdminAuditResult.ACCEPTED -> "$subject 요청이 접수되었습니다."
                AdminAuditResult.COMPLETED -> "${subject}이 완료되었습니다."
                AdminAuditResult.FAILED -> "${subject}이 실패했습니다."
            }
        return AdminAuditSafeProjection(summary, failureReason?.name)
    }
}

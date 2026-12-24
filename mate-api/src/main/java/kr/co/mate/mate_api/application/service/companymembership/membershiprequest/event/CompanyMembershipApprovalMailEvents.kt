package kr.co.mate.mate_api.application.service.companymembership.membershiprequest.event

import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipApprovalMailPort
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** 승인 시점의 수신 주소와 회사명을 커밋까지 메모리에서만 보관한다. */
class CompanyMembershipApprovalMailRequestedEvent(
    val requestId: Long,
    val recipient: Email,
    val companyName: String,
) {
    /** @return 수신 주소와 회사명을 제외한 신청 식별 정보 */
    override fun toString(): String = "CompanyMembershipApprovalMailRequestedEvent(requestId=$requestId)"
}

/** 승인 트랜잭션이 커밋된 뒤에만 외부 메일 서버를 호출한다. */
@Component
class CompanyMembershipApprovalMailRequestedListener(
    private val mail: CompanyMembershipApprovalMailPort,
) {
    private val logger = LoggerFactory.getLogger(CompanyMembershipApprovalMailRequestedListener::class.java)

    /**
     * 서버가 접수한 뒤에도 응답이 끊길 수 있어 재발송하지 않는다. 실패 시에도 승인과 앱 알림은 유지한다.
     * @param event 승인한 신청 한 건의 발송 정보
     */
    @Async(AsyncConfig.COMPANY_MEMBERSHIP_MAIL_TASK_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: CompanyMembershipApprovalMailRequestedEvent) {
        try {
            mail.send(event.recipient, event.companyName)
        } catch (_: Exception) {
            AppLog.warn(logger, "COMPANY_MEMBERSHIP_APPROVAL_MAIL_FAILED", "requestId=${event.requestId}")
        }
    }
}

package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.global.config.AsyncConfig
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.time.OffsetDateTime

/** 초대 저장이 끝날 때까지만 메모리에 들고 있을 메일 내용이며 문자열 출력에서는 개인정보와 token을 모두 숨긴다. */
class CompanyMembershipInvitationMailRequestedEvent(
    val invitationId: Long,
    val deliveryVersion: Long,
    val recipient: String,
    val companyName: String,
    val inviterName: String?,
    val message: String?,
    val rawInvitationToken: String,
) {
    override fun toString(): String =
        "CompanyMembershipInvitationMailRequestedEvent(invitationId=$invitationId, deliveryVersion=$deliveryVersion, " +
            "recipient=[REDACTED], companyName=[REDACTED], inviterName=[REDACTED], message=[REDACTED], rawInvitationToken=[REDACTED])"
}

/** 발송 전후 상태만 각각 짧게 DB에 기록해 메일 서버 응답을 기다리는 동안 회사와 초대 데이터를 잠그지 않는다. */
@Component
class CompanyMembershipInvitationMailDeliveryTransaction(
    private val invitations: CompanyMembershipInvitationPort,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(
        invitationId: Long,
        deliveryVersion: Long,
        now: OffsetDateTime,
    ): Boolean = invitations.claimDelivery(invitationId, deliveryVersion, now)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun complete(
        invitationId: Long,
        deliveryVersion: Long,
        status: CompanyMembershipInvitationMailStatus,
        now: OffsetDateTime,
    ) {
        invitations.completeDelivery(invitationId, deliveryVersion, status, now)
    }
}

/** 초대 DB 저장이 끝난 뒤 이번 발송 번호를 한 번만 선점한 경우에만 메일을 보낸다. */
@Component
class CompanyMembershipInvitationMailRequestedListener(
    private val transaction: CompanyMembershipInvitationMailDeliveryTransaction,
    private val mail: CompanyMembershipInvitationMailPort,
    private val clock: Clock,
) {
    @Async(AsyncConfig.COMPANY_MEMBERSHIP_MAIL_TASK_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: CompanyMembershipInvitationMailRequestedEvent) {
        try {
            val claimedAt = OffsetDateTime.now(clock)
            if (!transaction.claim(event.invitationId, event.deliveryVersion, claimedAt)) return

            val status =
                try {
                    // 발송 선점 기록을 먼저 끝낸 뒤 메일 서버를 호출해 DB 잠금과 네트워크 대기를 분리한다.
                    mail.send(
                        SendCompanyMembershipInvitationMailCommand(
                            event.recipient,
                            event.companyName,
                            event.inviterName,
                            event.message,
                            event.rawInvitationToken,
                        ),
                    )
                    CompanyMembershipInvitationMailStatus.SENT
                } catch (_: Exception) {
                    CompanyMembershipInvitationMailStatus.FAILED
                }
            transaction.complete(event.invitationId, event.deliveryVersion, status, OffsetDateTime.now(clock))
        } catch (_: Exception) {
            logger.warn(
                "초대 메일 commit 후 처리를 완료하지 못했습니다. invitationId={}, deliveryVersion={}",
                event.invitationId,
                event.deliveryVersion,
            )
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(CompanyMembershipInvitationMailRequestedListener::class.java)
    }
}

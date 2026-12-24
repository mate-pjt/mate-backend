package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipApprovalMailPort
import kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event.CompanyMembershipInvitationMailDeliveryTransaction
import kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event.CompanyMembershipInvitationMailRequestedEvent
import kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event.CompanyMembershipInvitationMailRequestedListener
import kr.co.mate.mate_api.application.service.companymembership.membershiprequest.event.CompanyMembershipApprovalMailRequestedEvent
import kr.co.mate.mate_api.application.service.companymembership.membershiprequest.event.CompanyMembershipApprovalMailRequestedListener
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.withSettings
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.transaction.event.TransactionalEventListenerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import java.time.Clock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 커밋 뒤에도 요청 스레드는 DB 연결을 갖고 있으므로 메일 서버를 기다리는 일은 다른 스레드에서 해야 한다. */
class CompanyMembershipMailRequestThreadTest {
    private val sendingThreads = LinkedBlockingQueue<Thread>()

    @Test
    @DisplayName("초대 메일은 요청 스레드가 아닌 곳에서 보낸다")
    fun invitationMail_isSentOutsideRequestThread() {
        assertSentOutsideRequestThread(
            CompanyMembershipInvitationMailRequestedEvent(3L, 1L, "recipient@example.invalid", "메이트", null, null, "raw-token"),
        )
    }

    @Test
    @DisplayName("소속 승인 메일은 요청 스레드가 아닌 곳에서 보낸다")
    fun approvalMail_isSentOutsideRequestThread() {
        assertSentOutsideRequestThread(
            CompanyMembershipApprovalMailRequestedEvent(17L, Email.of("applicant@example.invalid"), "메이트"),
        )
    }

    private fun assertSentOutsideRequestThread(event: Any) {
        AnnotationConfigApplicationContext().use { context ->
            context.beanFactory.registerSingleton("clock", Clock.systemUTC())
            context.beanFactory.registerSingleton("sourcePayloadProperties", SourcePayloadProperties())
            context.beanFactory.registerSingleton("claims", alwaysClaimed())
            context.beanFactory.registerSingleton("invitationMail", CompanyMembershipInvitationMailPort { recordThread() })
            context.beanFactory.registerSingleton("approvalMail", CompanyMembershipApprovalMailPort { _, _ -> recordThread() })
            context.register(
                AsyncConfig::class.java,
                BidNoticeAttachmentStreamingCallableInterceptor::class.java,
                TransactionalEventListenerFactory::class.java,
                CompanyMembershipInvitationMailRequestedListener::class.java,
                CompanyMembershipApprovalMailRequestedListener::class.java,
            )
            context.refresh()
            commitAfterPublishing(context, event)

            assertThat(sendingThreads.poll(10, TimeUnit.SECONDS)).isNotNull().isNotSameAs(Thread.currentThread())
        }
    }

    private fun recordThread() {
        sendingThreads.add(Thread.currentThread())
    }

    private fun alwaysClaimed(): CompanyMembershipInvitationMailDeliveryTransaction =
        mock(
            CompanyMembershipInvitationMailDeliveryTransaction::class.java,
            withSettings().defaultAnswer { call -> if (call.method.returnType == Boolean::class.javaPrimitiveType) true else null },
        )

    // DB 없이 요청 스레드에서 트랜잭션이 커밋된 순간만 재현한다.
    private fun commitAfterPublishing(
        context: AnnotationConfigApplicationContext,
        event: Any,
    ) {
        TransactionSynchronizationManager.initSynchronization()
        try {
            TransactionSynchronizationManager.setActualTransactionActive(true)
            context.publishEvent(event)
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED)
        } finally {
            TransactionSynchronizationManager.clear()
        }
    }
}

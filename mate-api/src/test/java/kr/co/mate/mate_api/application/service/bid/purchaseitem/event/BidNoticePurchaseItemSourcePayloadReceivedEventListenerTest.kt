package kr.co.mate.mate_api.application.service.bid.purchaseitem.event

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.never
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.core.task.TaskRejectedException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@SpringBootTest
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class BidNoticePurchaseItemSourcePayloadReceivedEventListenerTest {
    @Autowired
    private lateinit var eventPublisher: ApplicationEventPublisher

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var clock: Clock

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    @Test
    @DisplayName("구매품목 원문 이벤트는 transaction commit 이후에만 dispatcher로 전달된다")
    fun publishEvent_commit_dispatchesAndRollbackDoesNot() {
        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(event(101L))
        }
        transactionTemplate.executeWithoutResult { status ->
            eventPublisher.publishEvent(event(102L))
            status.setRollbackOnly()
        }

        verify(dispatcher, timeout(1_000)).dispatch(101L)
        verify(dispatcher, never()).dispatch(102L)
    }

    @Test
    @DisplayName("commit 뒤 제출 거부는 예외를 전파하지 않아 DB recovery 대상 상태를 보존한다")
    fun publishEvent_queueRejected_keepsCommittedFlowSuccessful() {
        doThrow(TaskRejectedException("queue full")).`when`(dispatcher).dispatch(103L)

        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(event(103L))
        }

        verify(dispatcher).dispatch(103L)
    }

    private fun event(jobId: Long) =
        MateEvent.create(
            BidNoticePurchaseItemSourcePayloadReceivedPayload(jobId),
            clock,
        )
}

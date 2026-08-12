package kr.co.mate.mate_api.application.service.bid.bidresult.event

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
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
class BidNoticeResultSourcePayloadReceivedEventListenerTest {
    @Autowired
    private lateinit var publisher: ApplicationEventPublisher

    @Autowired
    private lateinit var transaction: TransactionTemplate

    @Autowired
    private lateinit var clock: Clock

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    @Test
    fun `원문 접수 이벤트는 commit 이후에만 dispatcher로 전달된다`() {
        transaction.executeWithoutResult { publisher.publishEvent(event(101)) }
        verify(dispatcher, timeout(1_000)).dispatch(101)

        transaction.executeWithoutResult { status ->
            publisher.publishEvent(event(102))
            status.setRollbackOnly()
        }
        verify(dispatcher, never()).dispatch(102)
    }

    @Test
    fun `비동기 대기열 거부는 commit된 접수 transaction으로 전파되지 않는다`() {
        doThrow(TaskRejectedException("queue full")).`when`(dispatcher).dispatch(103)

        transaction.executeWithoutResult { publisher.publishEvent(event(103)) }

        verify(dispatcher).dispatch(103)
    }

    private fun event(jobId: Long): MateEvent<BidNoticeResultSourcePayloadReceivedPayload> =
        MateEvent.create(BidNoticeResultSourcePayloadReceivedPayload(jobId), clock)
}

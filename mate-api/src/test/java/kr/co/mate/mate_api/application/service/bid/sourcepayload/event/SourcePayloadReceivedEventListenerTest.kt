package kr.co.mate.mate_api.application.service.bid.sourcepayload.event

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.service.bid.sourcepayload.SourcePayloadProcessingDispatcher
import kr.co.mate.mate_api.global.event.MateEvent
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.never
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@SpringBootTest
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class SourcePayloadReceivedEventListenerTest {
    @Autowired
    private lateinit var eventPublisher: ApplicationEventPublisher

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var clock: Clock

    @MockitoBean
    private lateinit var dispatcher: SourcePayloadProcessingDispatcher

    @DisplayName("source payload received 이벤트는 transaction commit 이후 dispatcher에 전달된다")
    @Test
    fun publishEvent_afterCommit_dispatchesSourcePayloadId() {
        transactionTemplate.executeWithoutResult {
            eventPublisher.publishEvent(sourcePayloadReceivedEvent(sourcePayloadId = 101L))
        }

        verify(dispatcher, timeout(1_000)).dispatch(101L)
    }

    @DisplayName("transaction이 rollback되면 dispatcher가 실행되지 않는다")
    @Test
    fun publishEvent_afterRollback_doesNotDispatch() {
        transactionTemplate.executeWithoutResult { status ->
            eventPublisher.publishEvent(sourcePayloadReceivedEvent(sourcePayloadId = 102L))
            status.setRollbackOnly()
        }

        verify(dispatcher, never()).dispatch(102L)
    }

    private fun sourcePayloadReceivedEvent(sourcePayloadId: Long): MateEvent<SourcePayloadReceivedPayload> =
        MateEvent.create(
            payload = SourcePayloadReceivedPayload(sourcePayloadId),
            clock = clock,
        )
}

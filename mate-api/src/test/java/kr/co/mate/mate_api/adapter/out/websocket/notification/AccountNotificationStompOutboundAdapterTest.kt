package kr.co.mate.mate_api.adapter.out.websocket.notification

import kr.co.mate.mate_api.application.port.out.notificationrealtime.AccountNotificationRealtimeSignal
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.messaging.Message
import org.springframework.messaging.MessageHeaders
import org.springframework.messaging.converter.MessageConverter
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.messaging.support.ExecutorSubscribableChannel
import org.springframework.messaging.support.MessageBuilder
import java.util.concurrent.atomic.AtomicReference

class AccountNotificationStompOutboundAdapterTest {
    @Test
    fun `outbound adapter routes by account principal and sends only the fixed change payload`() {
        val channel = ExecutorSubscribableChannel()
        val sent = AtomicReference<Message<*>>()
        channel.subscribe(sent::set)
        val template = SimpMessagingTemplate(channel).apply { messageConverter = PassthroughMessageConverter }
        val adapter = AccountNotificationRealtimeWebSocketAdapter(template)

        adapter.publish(AccountNotificationRealtimeSignal(ACCOUNT_ID))

        val message = requireNotNull(sent.get())
        assertThat(message.headers[SimpMessageHeaderAccessor.DESTINATION_HEADER])
            .isEqualTo("/user/$ACCOUNT_ID${AccountNotificationRealtimeWebSocketAdapter.DESTINATION}")
        assertThat(message.payload).isEqualTo(AccountNotificationChangedMessage())
        val payload = message.payload as AccountNotificationChangedMessage
        assertThat(payload.type).isEqualTo("NOTIFICATION_CHANGED")
        assertThat(payload::class.java.declaredFields.map { it.name })
            .doesNotContain("accountId", "notificationId", "content", "title", "body")
    }

    private object PassthroughMessageConverter : MessageConverter {
        override fun fromMessage(
            message: Message<*>,
            targetClass: Class<*>,
        ): Any = message.payload

        override fun toMessage(
            payload: Any,
            headers: MessageHeaders?,
        ): Message<*> = MessageBuilder.withPayload(payload).copyHeaders(headers).build()
    }

    private companion object {
        const val ACCOUNT_ID = 42L
    }
}

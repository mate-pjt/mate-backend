package kr.co.mate.mate_api.global.event

import org.springframework.core.ResolvableType
import org.springframework.core.ResolvableTypeProvider
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Mate 내부 이벤트를 동일한 형식으로 전달하는 envelope다.
 *
 * [ResolvableTypeProvider]로 payload의 실제 타입을 Spring에 알려주므로
 * listener가 `MateEvent<구체Payload>` 형태로 안전하게 이벤트를 구독할 수 있다.
 */
data class MateEvent<T : MateEventPayload>(
    val eventId: UUID,
    val occurredAt: Instant,
    val version: Int,
    val payload: T,
) : ResolvableTypeProvider {
    val eventType: MateEventType
        get() = payload.eventType

    override fun getResolvableType(): ResolvableType =
        ResolvableType.forClassWithGenerics(
            MateEvent::class.java,
            ResolvableType.forInstance(payload),
        )

    companion object {
        private const val CURRENT_VERSION = 1

        /**
         * 호출자가 시스템 시간을 직접 조회하지 않도록 애플리케이션 [Clock]으로 발생 시각을 만든다.
         */
        fun <T : MateEventPayload> create(
            payload: T,
            clock: Clock,
            version: Int = CURRENT_VERSION,
        ): MateEvent<T> =
            MateEvent(
                eventId = UUID.randomUUID(),
                occurredAt = clock.instant(),
                version = version,
                payload = payload,
            )
    }
}

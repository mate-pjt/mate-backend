package kr.co.mate.mate_api.global.event

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class MateEventTest {
    private val fixedClock = Clock.fixed(Instant.parse("2026-06-24T00:00:00Z"), ZoneId.of("Asia/Seoul"))

    @Test
    @DisplayName("서로 다른 payload class로 만든 event는 서로 다른 ResolvableType generic을 가진다")
    fun getResolvableType_differentPayloadClasses_preservesConcretePayloadType() {
        val firstEvent = MateEvent.create(TestPayloadA("first"), fixedClock)
        val secondEvent = MateEvent.create(TestPayloadB(2L), fixedClock)

        val firstType = firstEvent.getResolvableType()
        val secondType = secondEvent.getResolvableType()

        assertThat(firstType.resolve()).isEqualTo(MateEvent::class.java)
        assertThat(firstType.getGeneric(0).resolve()).isEqualTo(TestPayloadA::class.java)
        assertThat(secondType.resolve()).isEqualTo(MateEvent::class.java)
        assertThat(secondType.getGeneric(0).resolve()).isEqualTo(TestPayloadB::class.java)
        assertThat(firstType).isNotEqualTo(secondType)
    }

    @Test
    @DisplayName("event type과 발생 시각과 기본 version은 payload와 Clock에서 결정된다")
    fun create_defaultVersion_usesPayloadEventTypeAndClock() {
        val event = MateEvent.create(TestPayloadA("source-payload"), fixedClock)

        assertThat(event.eventId).isNotNull()
        assertThat(event.eventType).isEqualTo(MateEventType.SOURCE_PAYLOAD_RECEIVED)
        assertThat(event.occurredAt).isEqualTo(Instant.parse("2026-06-24T00:00:00Z"))
        assertThat(event.version).isEqualTo(1)
        assertThat(event.payload).isEqualTo(TestPayloadA("source-payload"))
    }

    @Test
    @DisplayName("custom version을 지정하면 event version에 보존된다")
    fun create_customVersion_preservesVersion() {
        val event = MateEvent.create(TestPayloadA("source-payload"), fixedClock, version = 2)

        assertThat(event.version).isEqualTo(2)
    }

    private data class TestPayloadA(
        val value: String,
    ) : MateEventPayload {
        override val eventType: MateEventType = MateEventType.SOURCE_PAYLOAD_RECEIVED
    }

    private data class TestPayloadB(
        val sourcePayloadId: Long,
    ) : MateEventPayload {
        override val eventType: MateEventType = MateEventType.SOURCE_PAYLOAD_RECEIVED
    }
}

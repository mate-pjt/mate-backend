package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class AccountNotificationRealtimePropertiesTest {
    @Test
    fun `one and ten second connection timeouts are accepted at the inclusive boundaries`() {
        assertThat(AccountNotificationRealtimeProperties(Duration.ofSeconds(1)).connectTimeout).isEqualTo(Duration.ofSeconds(1))
        assertThat(AccountNotificationRealtimeProperties(Duration.ofSeconds(10)).connectTimeout).isEqualTo(Duration.ofSeconds(10))
    }

    @Test
    fun `zero and eleven second connection timeouts are rejected`() {
        listOf(Duration.ZERO, Duration.ofSeconds(11)).forEach { timeout ->
            assertThrows<IllegalArgumentException> { AccountNotificationRealtimeProperties(timeout) }
        }
    }

    @Test
    fun `fractional second connection timeout is rejected`() {
        assertThrows<IllegalArgumentException> { AccountNotificationRealtimeProperties(Duration.ofMillis(1_500)) }
    }
}

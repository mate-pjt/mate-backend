package kr.co.mate.mate_api.adapter.input.postgres.notification

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PostgresAccountNotificationChangeListenerBackoffTest {
    @Test
    fun `backoff doubles from one second caps at thirty and resets after connection`() {
        val backoff = AccountNotificationListenerBackoff()

        assertThat((1..7).map { backoff.nextDelay().seconds })
            .containsExactly(1L, 2L, 4L, 8L, 16L, 30L, 30L)

        backoff.reset()

        assertThat(backoff.nextDelay().seconds).isEqualTo(1L)
    }
}

package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class AuthRateLimitCounterTest {
    @Test
    fun `counter increments inside valid window`() {
        val counter =
            AuthRateLimitCounter(
                scope = AuthRateLimitScope.EMAIL_SEND_HOURLY,
                subjectDigest = "subject-digest",
                windowStartedAt = NOW,
                expiresAt = NOW.plusHours(1),
                attemptCount = 1,
            )

        assertThat(counter.increment()).isEqualTo(2)
        assertThat(counter.attemptCount).isEqualTo(2)
    }

    @Test
    fun `invalid window is rejected`() {
        assertThatThrownBy {
            AuthRateLimitCounter(
                scope = AuthRateLimitScope.IP_LOGIN_FAILURE,
                subjectDigest = "subject-digest",
                windowStartedAt = NOW,
                expiresAt = NOW,
                attemptCount = 0,
            )
        }.isInstanceOf(RuntimeException::class.java)
    }

    companion object {
        private val NOW = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}

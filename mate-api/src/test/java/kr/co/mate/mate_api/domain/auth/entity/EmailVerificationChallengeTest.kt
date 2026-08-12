package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.OffsetDateTime

class EmailVerificationChallengeTest {
    @Test
    fun `pending challenge becomes sent then verified`() {
        val challenge = pending()
        challenge.markSent(REQUESTED_AT.plusSeconds(1), Duration.ofMinutes(3))
        challenge.verify(REQUESTED_AT.plusMinutes(1))

        assertThat(challenge.status).isEqualTo(EmailVerificationChallengeStatus.VERIFIED)
        assertThat(challenge.codeDigest).isNull()
        assertThat(challenge.completedAt).isEqualTo(REQUESTED_AT.plusMinutes(1))
    }

    @Test
    fun `fifth invalid code locks challenge and terminal state cannot transition`() {
        val challenge = pending().also { it.markSent(REQUESTED_AT, Duration.ofMinutes(3)) }
        repeat(4) { assertThat(challenge.recordFailedAttempt(REQUESTED_AT.plusSeconds((it + 1).toLong()))).isFalse() }

        assertThat(challenge.recordFailedAttempt(REQUESTED_AT.plusSeconds(5))).isTrue()
        assertThat(challenge.status).isEqualTo(EmailVerificationChallengeStatus.LOCKED)
        assertThat(challenge.codeDigest).isNull()
        assertThatThrownBy { challenge.verify(REQUESTED_AT.plusSeconds(6)) }.isInstanceOf(RuntimeException::class.java)
    }

    @Test
    fun `sent challenge expires only at or after expiration`() {
        val challenge = pending().also { it.markSent(REQUESTED_AT, Duration.ofMinutes(3)) }

        assertThatThrownBy { challenge.expire(REQUESTED_AT.plusMinutes(2)) }.isInstanceOf(RuntimeException::class.java)
        challenge.expire(REQUESTED_AT.plusMinutes(3))
        assertThat(challenge.status).isEqualTo(EmailVerificationChallengeStatus.EXPIRED)
    }

    @Test
    fun `restored lifecycle rejects invalid failure counts and timestamps`() {
        assertThatThrownBy {
            EmailVerificationChallenge(
                email = Email.of("user@example.com"),
                codeDigest = "code-digest",
                status = EmailVerificationChallengeStatus.SENT,
                failedAttemptCount = 5,
                requestedAt = REQUESTED_AT,
                sentAt = REQUESTED_AT,
                expiresAt = REQUESTED_AT.plusMinutes(3),
            )
        }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy {
            EmailVerificationChallenge(
                email = Email.of("user@example.com"),
                codeDigest = null,
                status = EmailVerificationChallengeStatus.VERIFIED,
                failedAttemptCount = 0,
                requestedAt = REQUESTED_AT,
                sentAt = REQUESTED_AT.plusSeconds(10),
                expiresAt = REQUESTED_AT.plusMinutes(3),
                completedAt = REQUESTED_AT.plusSeconds(5),
            )
        }.isInstanceOf(RuntimeException::class.java)
    }

    @Test
    fun `sent challenge rejects verification and supersede before sent time`() {
        val sentAt = REQUESTED_AT.plusSeconds(10)
        val challenge = pending().also { it.markSent(sentAt, Duration.ofMinutes(3)) }

        assertThatThrownBy { challenge.verify(sentAt.minusSeconds(1)) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { challenge.supersede(sentAt.minusSeconds(1)) }.isInstanceOf(RuntimeException::class.java)
    }

    private fun pending() =
        EmailVerificationChallenge(
            email = Email.of("user@example.com"),
            codeDigest = "code-digest",
            status = EmailVerificationChallengeStatus.PENDING_SEND,
            failedAttemptCount = 0,
            requestedAt = REQUESTED_AT,
        )

    companion object {
        private val REQUESTED_AT = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}

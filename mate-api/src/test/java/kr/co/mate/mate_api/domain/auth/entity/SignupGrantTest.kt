package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class SignupGrantTest {
    @Test
    fun `consume and invalidate are distinct terminal transitions`() {
        val consumed = active("consumed")
        val invalidated = active("invalidated")

        consumed.consume(ISSUED_AT.plusMinutes(1))
        invalidated.invalidate(ISSUED_AT.plusMinutes(1))

        assertThat(consumed.status).isEqualTo(SignupGrantStatus.CONSUMED)
        assertThat(consumed.consumedAt).isNotNull()
        assertThat(consumed.invalidatedAt).isNull()
        assertThat(invalidated.status).isEqualTo(SignupGrantStatus.INVALIDATED)
        assertThat(invalidated.consumedAt).isNull()
        assertThat(invalidated.invalidatedAt).isNotNull()
    }

    @Test
    fun `terminal grant cannot transition again and expired grant cannot be consumed`() {
        val consumed = active("consumed")
        consumed.consume(ISSUED_AT.plusMinutes(1))

        assertThatThrownBy { consumed.invalidate(ISSUED_AT.plusMinutes(2)) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { active("expired").consume(ISSUED_AT.plusMinutes(10)) }
            .isInstanceOf(RuntimeException::class.java)
    }

    @Test
    fun construction_nonPositiveLifetime_rejectsInvalidGrantLifecycle() {
        listOf(ISSUED_AT, ISSUED_AT.minusNanos(1)).forEach { expiresAt ->
            assertThatThrownBy {
                SignupGrant(
                    verificationChallengeId = UUID.randomUUID(),
                    email = Email.of("invalid-lifetime@example.com"),
                    tokenDigest = "digest",
                    issuedAt = ISSUED_AT,
                    expiresAt = expiresAt,
                )
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        }
    }

    private fun active(digest: String) =
        SignupGrant(
            verificationChallengeId = UUID.randomUUID(),
            email = Email.of("user@example.com"),
            tokenDigest = digest,
            issuedAt = ISSUED_AT,
            expiresAt = ISSUED_AT.plusMinutes(10),
        )

    companion object {
        private val ISSUED_AT = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}

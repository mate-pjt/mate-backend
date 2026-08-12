package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class AccountLoginSessionTest {
    @Test
    fun `refresh rotation keeps absolute expiration`() {
        val session = active()
        val absoluteExpiration = session.refreshExpiresAt

        assertThat(session.isActiveAt(CREATED_AT.plusHours(1))).isTrue()
        assertThat(session.isActiveAt(absoluteExpiration)).isFalse()
        session.rotateRefreshToken("next-digest", CREATED_AT.plusHours(1))

        assertThat(session.refreshTokenDigest).isEqualTo("next-digest")
        assertThat(session.lastRefreshedAt).isEqualTo(CREATED_AT.plusHours(1))
        assertThat(session.refreshExpiresAt).isEqualTo(absoluteExpiration)
    }

    @Test
    fun `replacement requires replacement session id and terminal session cannot rotate`() {
        val session = active()
        val replacementId = UUID.randomUUID()

        assertThatThrownBy {
            session.revoke(AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN, CREATED_AT.plusMinutes(1))
        }.isInstanceOf(RuntimeException::class.java)

        session.revoke(
            AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN,
            CREATED_AT.plusMinutes(1),
            replacementId,
        )
        assertThat(session.refreshTokenDigest).isNull()
        assertThat(session.replacedBySessionId).isEqualTo(replacementId)
        assertThatThrownBy { session.rotateRefreshToken("another", CREATED_AT.plusHours(1)) }
            .isInstanceOf(RuntimeException::class.java)
    }

    @Test
    fun `refresh expiration uses approved revoke reason only`() {
        val session = active()
        session.revoke(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED, CREATED_AT.plusDays(7))

        assertThat(session.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED)
    }

    @Test
    fun `revoke cannot precede last refresh`() {
        val session = active()
        session.rotateRefreshToken("next-digest", CREATED_AT.plusHours(1))

        assertThatThrownBy {
            session.revoke(AccountLoginSessionRevokeReason.USER_LOGOUT, CREATED_AT.plusMinutes(30))
        }.isInstanceOf(RuntimeException::class.java)
    }

    @Test
    fun `refresh rotation cannot move last refreshed time backwards`() {
        val session = active()
        session.rotateRefreshToken("next-digest", CREATED_AT.plusHours(2))

        assertThatThrownBy {
            session.rotateRefreshToken("stale-digest", CREATED_AT.plusHours(1))
        }.isInstanceOf(RuntimeException::class.java)
        assertThat(session.refreshTokenDigest).isEqualTo("next-digest")
        assertThat(session.lastRefreshedAt).isEqualTo(CREATED_AT.plusHours(2))
    }

    @Test
    fun construction_nonPositiveAccountId_rejectsInvalidSessionOwner() {
        listOf(0L, -1L).forEach { accountId ->
            assertThatThrownBy {
                AccountLoginSession(
                    accountId = accountId,
                    clientType = AuthClientType.WEB,
                    refreshTokenDigest = "refresh-digest",
                    refreshExpiresAt = CREATED_AT.plusDays(7),
                    lastRefreshedAt = CREATED_AT,
                    createdAt = CREATED_AT,
                )
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        }
    }

    private fun active() =
        AccountLoginSession(
            accountId = 1L,
            clientType = AuthClientType.WEB,
            refreshTokenDigest = "refresh-digest",
            refreshExpiresAt = CREATED_AT.plusDays(7),
            lastRefreshedAt = CREATED_AT,
            createdAt = CREATED_AT,
        )

    companion object {
        private val CREATED_AT = OffsetDateTime.parse("2026-08-09T10:00:00+09:00")
    }
}

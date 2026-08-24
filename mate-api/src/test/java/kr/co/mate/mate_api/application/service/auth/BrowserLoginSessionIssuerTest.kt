package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class BrowserLoginSessionIssuerTest {
    private val sessions = mock(AccountLoginSessionPort::class.java)
    private val issuer = BrowserLoginSessionIssuer(sessions, AuthenticationProperties())

    @Test
    fun `first browser login inserts one active session with configured absolute expiry`() {
        `when`(sessions.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB)).thenReturn(null)

        val result = issuer.issue(ACCOUNT_ID, NEW_SESSION_ID, TOKEN, NOW)

        assertThat(result.replacedSessionId).isNull()
        assertThat(result.refreshExpiresAt).isEqualTo(NOW.plusDays(7))
        val inserted = insertedCommand()
        assertThat(inserted.id).isEqualTo(NEW_SESSION_ID)
        assertThat(inserted.refreshTokenDigest).isEqualTo(TOKEN.digest)
        assertThat(inserted.revokedAt).isNull()
    }

    @Test
    fun `active browser session is redacted and linked to its replacement before insert`() {
        `when`(sessions.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB))
            .thenReturn(existing(NOW.plusMinutes(1)))
        `when`(sessions.update(anyUpdate())).thenReturn(true)

        val result = issuer.issue(ACCOUNT_ID, NEW_SESSION_ID, TOKEN, NOW)

        assertThat(result.replacedSessionId).isEqualTo(EXISTING_SESSION_ID)
        val updated = updatedCommand()
        assertThat(updated.refreshTokenDigest).isNull()
        assertThat(updated.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN)
        assertThat(updated.replacedBySessionId).isEqualTo(NEW_SESSION_ID)
        verify(sessions).insert(anyInsert())
    }

    @Test
    fun `absolutely expired browser session is revoked as expired without replacement history`() {
        `when`(sessions.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB))
            .thenReturn(existing(NOW))
        `when`(sessions.update(anyUpdate())).thenReturn(true)

        val result = issuer.issue(ACCOUNT_ID, NEW_SESSION_ID, TOKEN, NOW)

        assertThat(result.replacedSessionId).isNull()
        val updated = updatedCommand()
        assertThat(updated.revokeReason).isEqualTo(AccountLoginSessionRevokeReason.REFRESH_TOKEN_EXPIRED)
        assertThat(updated.replacedBySessionId).isNull()
    }

    @Test
    fun `failed replacement persistence aborts before a new session is inserted`() {
        `when`(sessions.findUnrevokedByAccountAndClientForUpdate(ACCOUNT_ID, AuthClientType.WEB))
            .thenReturn(existing(NOW.plusMinutes(1)))
        `when`(sessions.update(anyUpdate())).thenReturn(false)

        val error = assertThrows<MateException> { issuer.issue(ACCOUNT_ID, NEW_SESSION_ID, TOKEN, NOW) }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun existing(expiresAt: OffsetDateTime) =
        AccountLoginSessionRecord(
            EXISTING_SESSION_ID,
            ACCOUNT_ID,
            AuthClientType.WEB,
            "existing-digest",
            expiresAt,
            NOW.minusDays(1),
            null,
            null,
            null,
            NOW.minusDays(1),
            NOW.minusDays(1),
        )

    private fun insertedCommand(): AccountLoginSessionInsertCommand =
        org.mockito.Mockito
            .mockingDetails(sessions)
            .invocations
            .single { it.method.name == "insert" }
            .getArgument(0)

    private fun updatedCommand(): AccountLoginSessionUpdateCommand =
        org.mockito.Mockito
            .mockingDetails(sessions)
            .invocations
            .single { it.method.name == "update" }
            .getArgument(0)

    private fun anyInsert(): AccountLoginSessionInsertCommand {
        any<AccountLoginSessionInsertCommand>()
        return AccountLoginSessionInsertCommand(
            NEW_SESSION_ID,
            ACCOUNT_ID,
            AuthClientType.WEB,
            "fallback",
            NOW.plusDays(7),
            NOW,
            null,
            null,
            null,
            NOW,
        )
    }

    private fun anyUpdate(): AccountLoginSessionUpdateCommand {
        any<AccountLoginSessionUpdateCommand>()
        return AccountLoginSessionUpdateCommand(EXISTING_SESSION_ID, null, NOW, NOW, null, null, NOW)
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        val EXISTING_SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NEW_SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000150")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
        val TOKEN = GeneratedRefreshToken(NEW_SESSION_ID, "$NEW_SESSION_ID.${"R".repeat(43)}", "new-digest")
    }
}

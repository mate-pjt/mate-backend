package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.AuthenticationCompanyMembership
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime
import java.util.UUID

class AuthenticationBoundaryValueTest {
    @Test
    fun `credential and session boundary values expose identity but redact every secret`() {
        val access = AuthenticationAccessToken("access.secret", NOW.plusMinutes(30))
        val refresh = BrowserRefreshToken(SESSION_ID, "refresh.secret")
        val completion = InitialBrowserSessionCompletionCommand(UUID.randomUUID(), "completion.secret", "https://mate.example")
        val logout =
            PreparedLogout(
                7L,
                ParsedRefreshToken(SESSION_ID, "submitted.digest"),
                GeneratedRefreshToken(SESSION_ID, "refresh.secret", "stored.digest"),
            )
        val record = sessionRecord()
        val insert = sessionInsert()
        val update = sessionUpdate()

        assertThat(access.expiresAt).isEqualTo(NOW.plusMinutes(30))
        assertThat(refresh.sessionId).isEqualTo(SESSION_ID)
        assertThat(record.updatedAt).isEqualTo(NOW)
        listOf(access, refresh, completion, logout, record, insert, update).forEach { value ->
            assertThat(value.toString())
                .contains("REDACTED")
                .doesNotContain("access.secret", "refresh.secret", "completion.secret", "submitted.digest", "stored.digest")
        }
    }

    @Test
    fun `membership response preserves the selected company and effective role`() {
        val membership = AuthenticationCompanyMembership(31L, CompanyRole.AGENT)

        assertThat(membership.companyId).isEqualTo(31L)
        assertThat(membership.role).isEqualTo(CompanyRole.AGENT)
    }

    @Test
    fun `social subject preserves an exact valid claim and rejects non canonical boundaries`() {
        assertThat(SocialSubject.of("google-subject").value).isEqualTo("google-subject")

        listOf("", " subject", "subject ", "x".repeat(256)).forEach { invalid ->
            val error = assertThrows<MateException> { SocialSubject.of(invalid) }
            assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
        }
    }

    private fun sessionRecord() =
        AccountLoginSessionRecord(
            SESSION_ID,
            7L,
            AuthClientType.WEB,
            "stored.digest",
            NOW.plusDays(7),
            NOW,
            NOW,
            AccountLoginSessionRevokeReason.USER_LOGOUT,
            null,
            NOW.minusDays(1),
            NOW,
        )

    private fun sessionInsert() =
        AccountLoginSessionInsertCommand(
            SESSION_ID,
            7L,
            AuthClientType.WEB,
            "stored.digest",
            NOW.plusDays(7),
            NOW,
            null,
            null,
            null,
            NOW,
        )

    private fun sessionUpdate() =
        AccountLoginSessionUpdateCommand(
            SESSION_ID,
            "stored.digest",
            NOW,
            NOW,
            AccountLoginSessionRevokeReason.USER_LOGOUT,
            null,
            NOW,
        )

    private companion object {
        val SESSION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000149")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T03:00:00Z")
    }
}

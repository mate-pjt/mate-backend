package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthRateLimitPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthRateLimitCounterRecord
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.config.properties.RateLimitProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import java.time.Duration
import java.time.OffsetDateTime

class AuthRateLimitServiceTest {
    @ParameterizedTest
    @EnumSource(
        value = AuthRateLimitScope::class,
        names = [
            "EMAIL_SEND_COOLDOWN",
            "EMAIL_SEND_HOURLY",
            "EMAIL_SEND_DAILY",
            "IP_SEND_HOURLY",
            "IP_SEND_DAILY",
        ],
    )
    fun reserveEmailSend_eachScopeAtLimit_blocksWithoutIncrementingAnyCounter(blockedScope: AuthRateLimitScope) {
        val port =
            RecordingRateLimitPort { command ->
                command.toRecord(
                    expiresAt = NOW.plus(windowFor(command.scope)),
                    attemptCount = if (blockedScope == command.scope) limitFor(command.scope) else 0,
                    nextAllowedAt =
                        if (blockedScope == AuthRateLimitScope.EMAIL_SEND_COOLDOWN && command.scope == blockedScope) {
                            NOW.plusSeconds(60)
                        } else {
                            null
                        },
                )
            }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        val decision = service.reserveEmailSend(EMAIL, "127.0.0.1", NOW)

        assertThat(decision).isInstanceOfSatisfying(RateLimitDecision.Blocked::class.java) {
            assertThat(it.retryAfterSeconds).isEqualTo(windowFor(blockedScope).seconds)
        }
        assertThat(port.updates).isEmpty()
    }

    @Test
    fun reserveEmailSend_atExactWindowExpiration_resetsAndIncrementsEveryCounter() {
        val port =
            RecordingRateLimitPort { command ->
                command.toRecord(
                    expiresAt = NOW,
                    attemptCount = limitFor(command.scope),
                    nextAllowedAt = NOW,
                )
            }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        assertThat(service.reserveEmailSend(EMAIL, "127.0.0.1", NOW)).isEqualTo(RateLimitDecision.Allowed)

        assertThat(port.updates).hasSize(10)
        SEND_SCOPES.forEach { scope ->
            val updates = port.updates.filter { it.scope == scope }
            assertThat(updates).hasSize(2)
            assertThat(updates.first().attemptCount).isZero()
            assertThat(updates.last().attemptCount).isEqualTo(1)
            assertThat(updates.last().windowStartedAt).isEqualTo(NOW)
            assertThat(updates.last().expiresAt).isEqualTo(NOW.plus(windowFor(scope)))
        }
        assertThat(port.updates.last { it.scope == AuthRateLimitScope.EMAIL_SEND_COOLDOWN }.nextAllowedAt)
            .isEqualTo(NOW.plusSeconds(60))
    }

    @Test
    fun reserveEmailSend_equivalentIpv6Forms_useSameRateLimitSubjects() {
        val subjects = mutableListOf<Pair<AuthRateLimitScope, String>>()
        val secrets = recordingSecrets(subjects)
        val port = RecordingRateLimitPort { command -> command.toRecord(expiresAt = command.expiresAt) }
        val service = AuthRateLimitService(port, secrets, properties())

        service.reserveEmailSend(EMAIL, "::1", NOW)
        service.reserveEmailSend(EMAIL, "0:0:0:0:0:0:0:1", NOW)

        val ipSubjects = subjects.filter { it.first in IP_SEND_SCOPES }.groupBy({ it.first }, { it.second })
        assertThat(ipSubjects.keys).containsExactlyInAnyOrderElementsOf(IP_SEND_SCOPES)
        ipSubjects.values.forEach { assertThat(it.distinct()).hasSize(1) }
    }

    @Test
    fun reserveEmailSend_invalidIp_rejectsBeforeCounterAccess() {
        val port = RecordingRateLimitPort { error("counter must not be accessed") }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        assertThatThrownBy { service.reserveEmailSend(EMAIL, "999.999.999.999", NOW) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        assertThat(port.findCommands).isEmpty()
        assertThat(port.updates).isEmpty()
    }

    @Test
    fun `login limit persists expired window reset even when the other counter is blocked`() {
        val port =
            RecordingRateLimitPort { command ->
                when (command.scope) {
                    AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE -> command.toRecord(expiresAt = NOW, attemptCount = 5)
                    AuthRateLimitScope.IP_LOGIN_FAILURE ->
                        command.toRecord(expiresAt = NOW.plusMinutes(15), attemptCount = 50)
                    else -> error("unexpected scope")
                }
            }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        val decision = service.lockLoginFailures(EMAIL, "127.0.0.1", NOW)

        assertThat(decision).isInstanceOfSatisfying(LoginFailureLimit.Blocked::class.java) {
            assertThat(it.retryAfterSeconds).isEqualTo(900)
        }
        assertThat(port.findCommands.map { it.scope })
            .containsExactly(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE, AuthRateLimitScope.IP_LOGIN_FAILURE)
        val reset = port.updates.single()
        assertThat(reset.scope).isEqualTo(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)
        assertThat(reset.attemptCount).isZero()
        assertThat(reset.windowStartedAt).isEqualTo(NOW)
    }

    @Test
    fun `allowed login admission checks failures and reserves only attempt counters`() {
        val port = RecordingRateLimitPort { command -> command.toRecord(expiresAt = NOW.plusMinutes(15)) }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        assertThat(service.reserveLoginAttempt(EMAIL, "127.0.0.1", NOW)).isEqualTo(LoginAttemptLimit.Allowed)

        assertThat(port.findCommands.map { it.scope })
            .containsExactly(
                AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT,
                AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE,
                AuthRateLimitScope.IP_LOGIN_ATTEMPT,
                AuthRateLimitScope.IP_LOGIN_FAILURE,
            )
        assertThat(port.updates.map { it.scope })
            .containsExactly(AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT, AuthRateLimitScope.IP_LOGIN_ATTEMPT)
        assertThat(port.updates).allSatisfy { assertThat(it.attemptCount).isEqualTo(1) }
    }

    @Test
    fun `login admission at attempt limit blocks without reserving any counter`() {
        val port =
            RecordingRateLimitPort { command ->
                command.toRecord(
                    expiresAt = NOW.plusMinutes(15),
                    attemptCount = if (command.scope == AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT) 5 else 0,
                )
            }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        val decision = service.reserveLoginAttempt(EMAIL, "127.0.0.1", NOW)

        assertThat(decision).isInstanceOfSatisfying(LoginAttemptLimit.Blocked::class.java) {
            assertThat(it.retryAfterSeconds).isEqualTo(900)
        }
        assertThat(port.updates).isEmpty()
    }

    @Test
    fun `allowed login failure increments both counters together`() {
        val port = RecordingRateLimitPort { command -> command.toRecord(expiresAt = NOW.plusMinutes(15)) }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        val allowed = service.lockLoginFailures(EMAIL, "127.0.0.1", NOW) as LoginFailureLimit.Allowed
        service.recordLoginFailure(allowed, NOW)

        assertThat(port.updates.map { it.scope })
            .containsExactly(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE, AuthRateLimitScope.IP_LOGIN_FAILURE)
        assertThat(port.updates).allSatisfy { assertThat(it.attemptCount).isEqualTo(1) }
    }

    @Test
    fun `successful login resets only email and ip combined counter`() {
        val port = RecordingRateLimitPort { command -> command.toRecord(expiresAt = NOW.plusMinutes(15), attemptCount = 4) }
        val service = AuthRateLimitService(port, recordingSecrets(), properties())

        service.resetEmailIpLoginFailures(EMAIL, "127.0.0.1", NOW)

        assertThat(port.findCommands.map { it.scope }).containsExactly(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)
        val reset = port.updates.single()
        assertThat(reset.scope).isEqualTo(AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE)
        assertThat(reset.attemptCount).isZero()
        assertThat(reset.expiresAt).isEqualTo(NOW.plusMinutes(15))
    }

    private class RecordingRateLimitPort(
        private val recordFactory: (AuthRateLimitCounterInsertCommand) -> AuthRateLimitCounterRecord,
    ) : AuthRateLimitPort {
        val findCommands = mutableListOf<AuthRateLimitCounterInsertCommand>()
        val updates = mutableListOf<AuthRateLimitCounterUpdateCommand>()

        override fun findOrCreateForUpdate(command: AuthRateLimitCounterInsertCommand): AuthRateLimitCounterRecord {
            findCommands += command
            return recordFactory(command)
        }

        override fun find(
            scope: AuthRateLimitScope,
            subjectDigest: String,
        ): AuthRateLimitCounterRecord? = null

        override fun update(command: AuthRateLimitCounterUpdateCommand): Boolean {
            updates += command
            return true
        }
    }

    private fun recordingSecrets(subjects: MutableList<Pair<AuthRateLimitScope, String>> = mutableListOf()): AuthenticationSecretPort =
        mock(AuthenticationSecretPort::class.java).also { secrets ->
            doAnswer { invocation ->
                val scope = invocation.getArgument<AuthRateLimitScope>(0)
                val subject = invocation.getArgument<String>(1)
                subjects += scope to subject
                "${scope.name}:$subject"
            }.`when`(secrets).digestRateLimitSubject(anyScope(), anyStringValue())
        }

    private fun AuthRateLimitCounterInsertCommand.toRecord(
        expiresAt: OffsetDateTime,
        attemptCount: Int = 0,
        nextAllowedAt: OffsetDateTime? = null,
    ) = AuthRateLimitCounterRecord(
        scope,
        subjectDigest,
        NOW.minus(windowFor(scope)),
        expiresAt,
        attemptCount,
        nextAllowedAt,
        NOW.minusSeconds(1),
    )

    private fun limitFor(scope: AuthRateLimitScope): Int =
        when (scope) {
            AuthRateLimitScope.EMAIL_SEND_COOLDOWN -> Int.MAX_VALUE
            AuthRateLimitScope.EMAIL_SEND_HOURLY -> 5
            AuthRateLimitScope.EMAIL_SEND_DAILY -> 10
            AuthRateLimitScope.IP_SEND_HOURLY -> 30
            AuthRateLimitScope.IP_SEND_DAILY -> 100
            else -> error("발송 제한 scope가 아닙니다: $scope")
        }

    private fun windowFor(scope: AuthRateLimitScope): Duration =
        when (scope) {
            AuthRateLimitScope.EMAIL_SEND_COOLDOWN -> Duration.ofSeconds(60)
            AuthRateLimitScope.EMAIL_SEND_HOURLY,
            AuthRateLimitScope.IP_SEND_HOURLY,
            -> Duration.ofHours(1)
            AuthRateLimitScope.EMAIL_SEND_DAILY,
            AuthRateLimitScope.IP_SEND_DAILY,
            -> Duration.ofDays(1)
            AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE,
            AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT,
            AuthRateLimitScope.IP_LOGIN_FAILURE,
            AuthRateLimitScope.IP_LOGIN_ATTEMPT,
            -> Duration.ofMinutes(15)
            else -> error("발송 제한 scope가 아닙니다: $scope")
        }

    private fun properties() =
        AuthenticationProperties(
            Duration.ofMinutes(3),
            Duration.ofMinutes(10),
            Duration.ofSeconds(60),
            KEY_A,
            KEY_B,
            "test@mate.local",
            RateLimitProperties(5, 10, 30, 100, 50, Duration.ofMinutes(10), 5, 50, Duration.ofMinutes(15)),
        )

    private fun anyScope(): AuthRateLimitScope {
        any<AuthRateLimitScope>()
        return AuthRateLimitScope.EMAIL_SEND_COOLDOWN
    }

    private fun anyStringValue(): String {
        any<String>()
        return ""
    }

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-10T12:00:00Z")
        private val EMAIL = Email.of("rate-limit@example.com")
        private val SEND_SCOPES =
            setOf(
                AuthRateLimitScope.EMAIL_SEND_COOLDOWN,
                AuthRateLimitScope.EMAIL_SEND_HOURLY,
                AuthRateLimitScope.EMAIL_SEND_DAILY,
                AuthRateLimitScope.IP_SEND_HOURLY,
                AuthRateLimitScope.IP_SEND_DAILY,
            )
        private val IP_SEND_SCOPES = setOf(AuthRateLimitScope.IP_SEND_HOURLY, AuthRateLimitScope.IP_SEND_DAILY)
        const val KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val KEY_B = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}

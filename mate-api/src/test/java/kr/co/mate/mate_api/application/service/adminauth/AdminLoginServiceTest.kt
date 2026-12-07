package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginOutcome
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginSession
import kr.co.mate.mate_api.application.port.input.adminauth.AdminPasswordChangeOutcome
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminCredentialPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminLoginCredential
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminPasswordHasherPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminLoginAttemptPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.application.port.out.adminauth.RecentLoginFailures
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminCredential
import kr.co.mate.mate_api.domain.adminaccount.AdminPasswordKind
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.domain.adminauth.AdminLoginResult
import kr.co.mate.mate_api.domain.adminauth.AdminPasswordRule
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private const val EMAIL = "super@example.invalid"
private const val IP = "203.0.113.10"
private const val GOOD = "correct-horse-battery"

class AdminLoginServiceTest {
    private val clock = MutableClock(Instant.parse("2026-12-06T00:00:00Z"))
    private val credentials = InMemoryCredentials()
    private val attempts = InMemoryAttempts()
    private val hasher = CountingHasher()
    private val accounts = mock(AdminAccountPort::class.java)
    private val sessions = mock(AdminSessionUseCase::class.java)
    private val sessionStore = mock(AdminSessionPort::class.java)
    private val service = AdminLoginService(credentials, attempts, hasher, accounts, sessions, sessionStore, AdminAuthProperties(), clock)

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private fun givenAccount(
        kind: AdminPasswordKind = AdminPasswordKind.PERMANENT,
        password: String = GOOD,
        status: AdminAccountStatus = AdminAccountStatus.ACTIVE,
        expiresAt: OffsetDateTime? = if (kind == AdminPasswordKind.TEMPORARY) now().plusHours(24) else null,
    ) {
        val account = AdminAccount(1, EMAIL, AdminRole.SUPER_ADMIN, status, "internal", now(), now())
        credentials.row = AdminLoginCredential(account, AdminCredential(1, "hash:$password", kind, expiresAt, 0, null))
        `when`(sessions.issue(EMAIL)).thenReturn(
            if (status == AdminAccountStatus.ACTIVE) AdminLoginSession("session", now().plusHours(12)) else null,
        )
    }

    @Test
    fun `없는 아이디 틀린 비밀번호 사용 중지는 모두 같은 실패이고 없는 아이디도 해시 비교를 한 번 한다`() {
        assertThat(service.login(EMAIL, GOOD, IP)).isEqualTo(AdminLoginOutcome.Failed)
        assertThat(hasher.nothingCalls).isEqualTo(1)

        givenAccount()
        assertThat(service.login(EMAIL, "wrong-password-1", IP)).isEqualTo(AdminLoginOutcome.Failed)
        givenAccount(status = AdminAccountStatus.DISABLED)
        assertThat(service.login(EMAIL, GOOD, IP)).isEqualTo(AdminLoginOutcome.Failed)
        assertThat(attempts.results()).containsExactly(AdminLoginResult.FAILED, AdminLoginResult.FAILED, AdminLoginResult.FAILED)
        assertThat(attempts.rows.map { it.accountId }).containsExactly(null, 1L, 1L)
    }

    @Test
    fun `5번째 실패에서 15분 잠그고 잠금 중에는 진짜 해시와 비교하지 않으며 잠금이 지나면 0부터 다시 센다`() {
        givenAccount()
        repeat(4) { service.login(" SUPER@example.invalid ", "wrong-password-1", IP) }
        assertThat(credentials.state()).isEqualTo(4 to null)

        service.login(EMAIL, "wrong-password-1", IP)
        assertThat(credentials.state()).isEqualTo(5 to now().plusMinutes(15))

        val compared = hasher.matchCalls
        assertThat(service.login(EMAIL, GOOD, IP)).isEqualTo(AdminLoginOutcome.Failed)
        assertThat(hasher.matchCalls).isEqualTo(compared)
        assertThat(attempts.results().last()).isEqualTo(AdminLoginResult.LOCKED)

        clock.advance(Duration.ofMinutes(15))
        service.login(EMAIL, "wrong-password-1", IP)
        assertThat(credentials.state()).isEqualTo(1 to null)
        assertThat(service.login(EMAIL, GOOD, IP)).isInstanceOf(AdminLoginOutcome.Succeeded::class.java)
        assertThat(credentials.state()).isEqualTo(0 to null)
        assertThat(attempts.results().last()).isEqualTo(AdminLoginResult.SUCCEEDED)
    }

    @Test
    fun `임시 비밀번호는 변경 요구 만료되면 만료이고 둘 다 비밀번호가 맞을 때만 구분된다`() {
        givenAccount(kind = AdminPasswordKind.TEMPORARY, password = "Temporary1234567")
        assertThat(service.login(EMAIL, "Temporary1234567", IP)).isEqualTo(AdminLoginOutcome.PasswordChangeRequired)

        clock.advance(Duration.ofHours(24))
        assertThat(service.login(EMAIL, "Temporary1234567", IP)).isEqualTo(AdminLoginOutcome.TemporaryExpired)
        assertThat(service.login(EMAIL, "Temporary7654321", IP)).isEqualTo(AdminLoginOutcome.Failed)
    }

    @Test
    fun `같은 IP 실패가 20번이면 비밀번호를 보지 않고 막고 가장 이른 실패 기준으로 재시도 시간을 준다`() {
        givenAccount()
        repeat(20) {
            service.login("nobody@example.invalid", "x", IP)
            clock.advance(Duration.ofSeconds(30))
        }
        val compared = hasher.matchCalls + hasher.nothingCalls

        val limited = service.login(EMAIL, GOOD, IP)

        assertThat(limited).isEqualTo(AdminLoginOutcome.RateLimited(300))
        assertThat(hasher.matchCalls + hasher.nothingCalls).isEqualTo(compared)
        assertThat(attempts.results().last()).isEqualTo(AdminLoginResult.RATE_LIMITED)
        assertThat(service.login(EMAIL, GOOD, "198.51.100.7")).isInstanceOf(AdminLoginOutcome.Succeeded::class.java)
    }

    @Test
    fun `첫 비밀번호 설정은 규칙을 어기면 아무것도 바꾸지 않고 맞으면 영구 비밀번호 이력 세션을 남긴다`() {
        givenAccount(kind = AdminPasswordKind.TEMPORARY, password = "Temporary1234567")

        assertThat(service.completeInitialPassword(EMAIL, "Temporary1234567", "short", IP))
            .isEqualTo(AdminLoginOutcome.PolicyViolation(AdminPasswordRule.TOO_SHORT))
        assertThat(credentials.savedPermanent).isNull()

        val outcome = service.completeInitialPassword(EMAIL, "Temporary1234567", GOOD, IP)

        assertThat(outcome).isInstanceOf(AdminLoginOutcome.Succeeded::class.java)
        assertThat(credentials.savedPermanent).isEqualTo("hash:$GOOD")
        verify(accounts).appendEvent(credentials.row!!.account, AdminAccountAction.PASSWORD_CHANGED, "admin-account:1", now())
    }

    @Test
    fun `첫 비밀번호 설정 중 계정이 사용 중지되면 비밀번호와 이력을 남기지 않고 실패한다`() {
        givenAccount(kind = AdminPasswordKind.TEMPORARY, password = "Temporary1234567")
        // 비밀번호 확인 뒤 다른 거래가 계정을 사용 중지해, 계정을 잠그고 다시 읽는 세션 발급이 실패한 경우다.
        `when`(sessions.issue(EMAIL)).thenReturn(null)

        val outcome = service.completeInitialPassword(EMAIL, "Temporary1234567", GOOD, IP)

        assertThat(outcome).isEqualTo(AdminLoginOutcome.Failed)
        assertThat(credentials.savedPermanent).isNull()
        verifyNoInteractions(accounts)
        assertThat(attempts.results().last()).isEqualTo(AdminLoginResult.FAILED)
    }

    @Test
    fun `첫 비밀번호 설정은 영구 비밀번호나 만료된 임시 비밀번호로는 할 수 없다`() {
        givenAccount()
        assertThat(service.completeInitialPassword(EMAIL, GOOD, "another-horse-battery", IP)).isEqualTo(AdminLoginOutcome.Failed)

        givenAccount(kind = AdminPasswordKind.TEMPORARY, password = "Temporary1234567", expiresAt = now())
        assertThat(service.completeInitialPassword(EMAIL, "Temporary1234567", GOOD, IP)).isEqualTo(AdminLoginOutcome.TemporaryExpired)
        assertThat(credentials.savedPermanent).isNull()
    }

    @Test
    fun `비밀번호 변경은 지금 비밀번호가 틀리면 실패 횟수만 늘리고 해시는 그대로 둔다`() {
        givenAccount()

        assertThat(service.changePassword(EMAIL, "wrong-password-1", "another-horse-battery"))
            .isEqualTo(AdminPasswordChangeOutcome.CurrentPasswordMismatch)
        assertThat(credentials.state()).isEqualTo(1 to null)
        assertThat(credentials.savedPermanent).isNull()
        verifyNoInteractions(sessionStore)
    }

    @Test
    fun `비밀번호 변경은 규칙 위반이면 아무것도 바꾸지 않고 잠겨 있으면 잠금이 풀릴 때까지의 초를 준다`() {
        givenAccount()
        assertThat(
            service.changePassword(EMAIL, GOOD, GOOD),
        ).isEqualTo(AdminPasswordChangeOutcome.PolicyViolation(AdminPasswordRule.SAME_AS_CURRENT))
        assertThat(credentials.savedPermanent).isNull()

        repeat(5) { service.changePassword(EMAIL, "wrong-password-1", "another-horse-battery") }
        clock.advance(Duration.ofMinutes(5))
        assertThat(service.changePassword(EMAIL, GOOD, "another-horse-battery")).isEqualTo(AdminPasswordChangeOutcome.Locked(600))
        verifyNoInteractions(sessionStore)
    }

    @Test
    fun `사용 중지된 계정의 비밀번호 변경은 실패 횟수도 바꾸지 않고 바로 거절한다`() {
        givenAccount(status = AdminAccountStatus.DISABLED)

        assertThatThrownBy { service.changePassword(EMAIL, "wrong-password-1", "another-horse-battery") }
            .isInstanceOf(MateException::class.java)
        assertThat(credentials.state()).isEqualTo(0 to null)
        assertThat(credentials.savedPermanent).isNull()
        verifyNoInteractions(sessionStore)
    }

    @Test
    fun `비밀번호 변경이 성공하면 해시를 바꾸고 이력을 남기고 모든 세션을 끝낸 뒤 새 세션을 준다`() {
        givenAccount()

        val outcome = service.changePassword(EMAIL, GOOD, "another-horse-battery")

        assertThat(outcome).isInstanceOf(AdminPasswordChangeOutcome.Changed::class.java)
        assertThat(credentials.savedPermanent).isEqualTo("hash:another-horse-battery")
        verify(accounts).appendEvent(credentials.row!!.account, AdminAccountAction.PASSWORD_CHANGED, "admin-account:1", now())
        verify(sessionStore).revokeAllForAccount(1, now())
        verify(sessions).issue(EMAIL)
    }

    private data class Attempt(
        val accountId: Long?,
        val ip: String,
        val result: AdminLoginResult,
        val at: OffsetDateTime,
    )

    private class InMemoryAttempts : AdminLoginAttemptPort {
        val rows = mutableListOf<Attempt>()

        fun results() = rows.map { it.result }

        override fun recentFailures(
            clientIp: String,
            since: OffsetDateTime,
        ): RecentLoginFailures {
            val failures = rows.filter { it.ip == clientIp && it.at >= since && it.result.countsAsFailure }
            return RecentLoginFailures(failures.size, failures.minOfOrNull { it.at })
        }

        override fun record(
            adminAccountId: Long?,
            clientIp: String,
            result: AdminLoginResult,
            now: OffsetDateTime,
        ) {
            rows += Attempt(adminAccountId, clientIp, result, now)
        }
    }

    private class InMemoryCredentials : AdminCredentialPort {
        var row: AdminLoginCredential? = null
        var savedPermanent: String? = null

        fun state() = row!!.credential.let { it.failedAttemptCount to it.lockedUntil }

        override fun findByLoginIdForUpdate(loginId: String): AdminLoginCredential? = row?.takeIf { it.account.email == loginId }

        override fun updateFailures(
            adminAccountId: Long,
            failedAttemptCount: Int,
            lockedUntil: OffsetDateTime?,
            now: OffsetDateTime,
        ) {
            val c = row!!.credential
            row =
                AdminLoginCredential(
                    row!!.account,
                    AdminCredential(c.adminAccountId, c.passwordHash, c.kind, c.temporaryExpiresAt, failedAttemptCount, lockedUntil),
                )
        }

        override fun savePermanent(
            adminAccountId: Long,
            passwordHash: String,
            now: OffsetDateTime,
        ) {
            savedPermanent = passwordHash
        }

        override fun saveTemporary(
            adminAccountId: Long,
            passwordHash: String,
            expiresAt: OffsetDateTime,
            now: OffsetDateTime,
        ) = error("이 테스트에서는 쓰지 않는다")
    }

    private class CountingHasher : AdminPasswordHasherPort {
        var matchCalls = 0
        var nothingCalls = 0

        override fun generateTemporary(): String = error("이 테스트에서는 쓰지 않는다")

        override fun hash(rawPassword: String): String = "hash:$rawPassword"

        override fun matches(
            rawPassword: String,
            passwordHash: String,
        ): Boolean {
            matchCalls++
            return passwordHash == "hash:$rawPassword"
        }

        override fun matchesNothing(rawPassword: String): Boolean {
            nothingCalls++
            return false
        }
    }

    private class MutableClock(
        private var instant: Instant,
    ) : Clock() {
        fun advance(duration: Duration) {
            instant = instant.plus(duration)
        }

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = instant
    }
}

package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.adapter.out.security.auth.JcaAuthenticationSecretAdapter
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.application.port.out.adminauth.NewAdminSession
import kr.co.mate.mate_api.application.port.out.adminauth.StoredAdminSession
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.JwtKeyProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

class AdminSessionServiceTest {
    private val start = Instant.parse("2026-12-05T00:00:00Z")
    private val clock = MutableClock(start)
    private val port = InMemoryAdminSessionPort()
    private val jwtProperties =
        JwtProperties(
            "issuer",
            "audience",
            Duration.ofMinutes(30),
            JwtKeyProperties("test", Base64.getEncoder().encodeToString(ByteArray(32) { 1 })),
        )
    private val service =
        AdminSessionService(port, JcaAuthenticationSecretAdapter(SecureRandom(), jwtProperties), AdminAuthProperties(), clock)

    @Test
    fun `사용 중인 계정은 세션을 받고 그 세션으로 계정을 확인한다`() {
        port.accounts += account(1, "ops@example.invalid", AdminAccountStatus.ACTIVE)

        val session = requireNotNull(service.issue("ops@example.invalid"))

        assertThat(session.expiresAt).isEqualTo(OffsetDateTime.ofInstant(start, ZoneOffset.UTC).plusHours(12))
        assertThat(port.rows.single().tokenDigest).isNotEqualTo(session.token)
        assertThat(service.authenticate(session.token)?.id).isEqualTo(1)
        assertThat(session.toString()).doesNotContain(session.token)
    }

    @Test
    fun `허용 목록에 없거나 사용 중지된 계정은 세션을 받지 못한다`() {
        port.accounts += account(2, "off@example.invalid", AdminAccountStatus.DISABLED)

        assertThat(service.issue("nobody@example.invalid")).isNull()
        assertThat(service.issue("off@example.invalid")).isNull()
        assertThat(port.rows).isEmpty()
    }

    @Test
    fun `형식이 틀리거나 검증값이 다르거나 만료·로그아웃·사용 중지된 세션은 계정을 돌려주지 않는다`() {
        val account = account(1, "ops@example.invalid", AdminAccountStatus.ACTIVE)
        port.accounts += account
        val token = requireNotNull(service.issue("ops@example.invalid")).token
        val sessionId = token.substringBefore('.')

        assertThat(service.authenticate("not-a-token")).isNull()
        assertThat(service.authenticate("$sessionId.${"A".repeat(43)}")).isNull()

        clock.now = start.plus(Duration.ofHours(12))
        assertThat(service.authenticate(token)).isNull()

        clock.now = start
        port.accounts[0] = account.copy(status = AdminAccountStatus.DISABLED)
        assertThat(service.authenticate(token)).isNull()

        port.accounts[0] = account
        assertThat(service.authenticate(token)).isNotNull()
        service.logout(token)
        assertThat(service.authenticate(token)).isNull()
    }

    @Test
    fun `쿠키가 없거나 모르는 쿠키로 로그아웃해도 오류 없이 끝난다`() {
        service.logout(null)
        service.logout("${UUID.randomUUID()}.${"A".repeat(43)}")

        assertThat(port.rows).isEmpty()
    }

    private fun account(
        id: Long,
        email: String,
        status: AdminAccountStatus,
    ): AdminAccount {
        val at = OffsetDateTime.ofInstant(start, ZoneOffset.UTC)
        return AdminAccount(id, email, AdminRole.OPERATOR, status, "internal-api", at, at)
    }

    private class MutableClock(
        var now: Instant,
    ) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this

        override fun instant(): Instant = now
    }

    private class Row(
        val session: NewAdminSession,
        var revokedAt: OffsetDateTime? = null,
    ) {
        val tokenDigest: String get() = session.tokenDigest
    }

    /** 만료·종료·사용 중지 조건만 흉내 내는 테스트용 세션 저장소다. 실제 SQL 조건은 영속성 통합 테스트가 확인한다. */
    private class InMemoryAdminSessionPort : AdminSessionPort {
        val accounts = mutableListOf<AdminAccount>()
        val rows = mutableListOf<Row>()

        override fun findActiveAccountByEmail(email: String): AdminAccount? =
            accounts.firstOrNull { it.email == email && it.status == AdminAccountStatus.ACTIVE }

        override fun insert(session: NewAdminSession) {
            rows += Row(session)
        }

        override fun findUsable(
            sessionId: UUID,
            now: OffsetDateTime,
        ): StoredAdminSession? {
            val row = rows.firstOrNull { it.session.id == sessionId && it.revokedAt == null && it.session.expiresAt > now } ?: return null
            val account =
                accounts.firstOrNull { it.id == row.session.adminAccountId && it.status == AdminAccountStatus.ACTIVE } ?: return null
            return StoredAdminSession(row.session.id, row.tokenDigest, account)
        }

        override fun revoke(
            sessionId: UUID,
            now: OffsetDateTime,
        ) {
            rows.filter { it.session.id == sessionId && it.revokedAt == null }.forEach { it.revokedAt = now }
        }

        override fun revokeAllForAccount(
            adminAccountId: Long,
            now: OffsetDateTime,
        ) {
            rows.filter { it.session.adminAccountId == adminAccountId && it.revokedAt == null }.forEach { it.revokedAt = now }
        }
    }
}

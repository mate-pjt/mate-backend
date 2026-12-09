package kr.co.mate.mate_api.application.service.adminaccount

import kr.co.mate.mate_api.application.port.input.adminaccount.CreateAdminAccountCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.IssueTemporaryPasswordCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.UpdateAdminAccountCommand
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminCredentialPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminLoginCredential
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminPasswordHasherPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus.ACTIVE
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus.DISABLED
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.domain.adminaccount.AdminRole.OPERATOR
import kr.co.mate.mate_api.domain.adminaccount.AdminRole.SUPER_ADMIN
import kr.co.mate.mate_api.global.exception.AdminAccountErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AdminAccountServiceTest {
    private val port = InMemoryAdminAccountPort()
    private val sessions = mock(AdminSessionPort::class.java)
    private val credentials = InMemoryCredentialPort()
    private val service =
        AdminAccountService(port, sessions, credentials, FakeHasher(), Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneOffset.UTC))

    @Test
    fun `추가는 이메일을 정규화해 ACTIVE로 저장하고 CREATED 이력을 남긴다`() {
        val created = service.create(CreateAdminAccountCommand("  Ops.Lead@Example.COM ", OPERATOR, "internal"))

        assertThat(created.email).isEqualTo("ops.lead@example.com")
        assertThat(created.status).isEqualTo(ACTIVE)
        assertThat(created.createdBy).isEqualTo("internal")
        assertThat(port.events).containsExactly(Event(created.id, AdminAccountAction.CREATED, OPERATOR, ACTIVE, "internal"))
        assertThat(service.list().map { it.email }).containsExactly("ops.lead@example.com")
    }

    @Test
    fun `대소문자만 다른 같은 이메일은 중복이고 형식이 틀린 이메일은 입력 오류다`() {
        service.create(CreateAdminAccountCommand("a@example.com", OPERATOR, "internal"))

        assertError(AdminAccountErrorCode.EMAIL_DUPLICATED) {
            service.create(CreateAdminAccountCommand("A@EXAMPLE.com", SUPER_ADMIN, "internal"))
        }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.create(CreateAdminAccountCommand("not-an-email", OPERATOR, "internal")) }
        assertThat(port.events).hasSize(1)
    }

    @Test
    fun `빈 변경과 없는 계정은 거절한다`() {
        val id = superAdmin("a@example.com")

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.update(UpdateAdminAccountCommand(id, null, null, "internal")) }
        assertError(AdminAccountErrorCode.NOT_FOUND) { service.update(UpdateAdminAccountCommand(999, OPERATOR, null, "internal")) }
    }

    @Test
    fun `마지막 사용 중 최고 관리자는 내리거나 막을 수 없고 두 번째가 있으면 가능하다`() {
        val first = superAdmin("a@example.com")
        assertError(AdminAccountErrorCode.LAST_SUPER_ADMIN) { service.update(UpdateAdminAccountCommand(first, OPERATOR, null, "internal")) }
        assertError(AdminAccountErrorCode.LAST_SUPER_ADMIN) { service.update(UpdateAdminAccountCommand(first, null, DISABLED, "internal")) }

        superAdmin("b@example.com")
        val demoted = service.update(UpdateAdminAccountCommand(first, OPERATOR, DISABLED, "internal"))

        assertThat(demoted.role).isEqualTo(OPERATOR)
        assertThat(demoted.status).isEqualTo(DISABLED)
        assertThat(port.events.filter { it.accountId == first }.map { it.action })
            .containsExactly(AdminAccountAction.CREATED, AdminAccountAction.ROLE_CHANGED, AdminAccountAction.STATUS_CHANGED)
        assertThat(port.events.last()).isEqualTo(Event(first, AdminAccountAction.STATUS_CHANGED, OPERATOR, DISABLED, "internal"))
    }

    @Test
    fun `현재 값과 같은 변경은 이력 없이 현재 계정을 돌려준다`() {
        val id = superAdmin("a@example.com")
        val before = port.events.size

        val unchanged = service.update(UpdateAdminAccountCommand(id, SUPER_ADMIN, ACTIVE, "internal"))

        assertThat(unchanged.role).isEqualTo(SUPER_ADMIN)
        assertThat(port.events).hasSize(before)
    }

    @Test
    fun `운영자를 사용 중지하면 마지막 최고 관리자 규칙에 걸리지 않고 그 운영자의 세션을 끝낸다`() {
        superAdmin("a@example.com")
        val operator = service.create(CreateAdminAccountCommand("op@example.com", OPERATOR, "internal")).id

        assertThat(service.update(UpdateAdminAccountCommand(operator, null, DISABLED, "internal")).status).isEqualTo(DISABLED)
        verify(sessions).revokeAllForAccount(operator, OffsetDateTime.parse("2026-12-04T00:00:00Z"))
    }

    @Test
    fun `역할만 바꾸면 열린 관리자 세션을 끝내지 않는다`() {
        superAdmin("a@example.com")
        val operator = service.create(CreateAdminAccountCommand("op@example.com", OPERATOR, "internal")).id

        service.update(UpdateAdminAccountCommand(operator, SUPER_ADMIN, null, "internal"))

        verifyNoInteractions(sessions)
    }

    @Test
    fun `임시 비밀번호 발급은 24시간짜리 비밀번호를 저장하고 열린 세션을 끝내고 이력을 남긴다`() {
        val id = superAdmin("a@example.com")

        val issued = service.issueTemporaryPassword(IssueTemporaryPasswordCommand(id, "admin-account:9"))

        assertThat(issued.expiresAt).isEqualTo(OffsetDateTime.parse("2026-12-05T00:00:00Z"))
        assertThat(credentials.rows.getValue(id)).isEqualTo(Saved("hash:${issued.temporaryPassword}", issued.expiresAt))
        assertThat(issued.toString()).doesNotContain(issued.temporaryPassword)
        verify(sessions).revokeAllForAccount(id, OffsetDateTime.parse("2026-12-04T00:00:00Z"))
        assertThat(
            port.events.last(),
        ).isEqualTo(Event(id, AdminAccountAction.TEMPORARY_PASSWORD_ISSUED, SUPER_ADMIN, ACTIVE, "admin-account:9"))
    }

    @Test
    fun `다시 발급하면 두 번째 비밀번호만 저장된다`() {
        val id = superAdmin("a@example.com")

        val first = service.issueTemporaryPassword(IssueTemporaryPasswordCommand(id, "internal"))
        val second = service.issueTemporaryPassword(IssueTemporaryPasswordCommand(id, "internal"))

        assertThat(second.temporaryPassword).isNotEqualTo(first.temporaryPassword)
        assertThat(credentials.rows.getValue(id).hash).isEqualTo("hash:${second.temporaryPassword}")
    }

    @Test
    fun `없는 계정에는 발급하지 않는다`() {
        assertError(AdminAccountErrorCode.NOT_FOUND) { service.issueTemporaryPassword(IssueTemporaryPasswordCommand(999, "internal")) }

        assertThat(credentials.rows).isEmpty()
        verifyNoInteractions(sessions)
    }

    private fun superAdmin(email: String): Long = service.create(CreateAdminAccountCommand(email, SUPER_ADMIN, "internal")).id

    private fun assertError(
        expected: ErrorCode,
        action: () -> Unit,
    ) {
        assertThat(assertThrows<MateException> { action() }.errorCode).isEqualTo(expected)
    }

    private data class Event(
        val accountId: Long,
        val action: AdminAccountAction,
        val role: AdminRole,
        val status: AdminAccountStatus,
        val actor: String,
    )

    /** 이메일 unique 제약과 잠금 조회 결과만 흉내 내는 테스트용 저장소다. */
    private class InMemoryAdminAccountPort : AdminAccountPort {
        val rows = linkedMapOf<Long, AdminAccount>()
        val events = mutableListOf<Event>()

        override fun findAll(): List<AdminAccount> = rows.values.toList()

        override fun findByIdForShare(adminAccountId: Long): AdminAccount? = rows[adminAccountId]

        override fun insertIfAbsent(
            email: String,
            role: AdminRole,
            createdBy: String,
            now: OffsetDateTime,
        ): AdminAccount? {
            if (rows.values.any { it.email == email }) return null
            val id = rows.size + 1L
            return AdminAccount(id, email, role, ACTIVE, createdBy, now, now).also { rows[id] = it }
        }

        override fun lockWithActiveSuperAdmins(adminAccountId: Long): List<AdminAccount> =
            rows.values.filter { it.id == adminAccountId || it.isActiveSuperAdmin }

        override fun update(
            adminAccountId: Long,
            role: AdminRole,
            status: AdminAccountStatus,
            now: OffsetDateTime,
        ): AdminAccount =
            rows.getValue(adminAccountId).copy(role = role, status = status, updatedAt = now).also { rows[adminAccountId] = it }

        override fun appendEvent(
            account: AdminAccount,
            action: AdminAccountAction,
            actor: String,
            now: OffsetDateTime,
        ) {
            events += Event(account.id, action, account.role, account.status, actor)
        }
    }

    private data class Saved(
        val hash: String,
        val expiresAt: OffsetDateTime,
    )

    private class InMemoryCredentialPort : AdminCredentialPort {
        val rows = linkedMapOf<Long, Saved>()

        override fun saveTemporary(
            adminAccountId: Long,
            passwordHash: String,
            expiresAt: OffsetDateTime,
            now: OffsetDateTime,
        ) {
            rows[adminAccountId] = Saved(passwordHash, expiresAt)
        }

        override fun findByLoginIdForUpdate(loginId: String): AdminLoginCredential? = error("이 테스트에서는 쓰지 않는다")

        override fun updateFailures(
            adminAccountId: Long,
            failedAttemptCount: Int,
            lockedUntil: OffsetDateTime?,
            now: OffsetDateTime,
        ) = error("이 테스트에서는 쓰지 않는다")

        override fun savePermanent(
            adminAccountId: Long,
            passwordHash: String,
            now: OffsetDateTime,
        ) = error("이 테스트에서는 쓰지 않는다")
    }

    /** 매번 다른 임시 비밀번호를 만들고, 해시는 원문 앞에 표시만 붙인다. */
    private class FakeHasher : AdminPasswordHasherPort {
        private var sequence = 0

        override fun generateTemporary(): String = "Temporary${++sequence}"

        override fun hash(rawPassword: String): String = "hash:$rawPassword"

        override fun matches(
            rawPassword: String,
            passwordHash: String,
        ): Boolean = passwordHash == "hash:$rawPassword"

        override fun matchesNothing(rawPassword: String): Boolean = false
    }
}

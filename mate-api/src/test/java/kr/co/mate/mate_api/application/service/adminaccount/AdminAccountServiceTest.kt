package kr.co.mate.mate_api.application.service.adminaccount

import kr.co.mate.mate_api.application.port.input.adminaccount.CreateAdminAccountCommand
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus.ACTIVE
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
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AdminAccountServiceTest {
    private val port = InMemoryAdminAccountPort()
    private val service = AdminAccountService(port, Clock.fixed(Instant.parse("2026-12-04T00:00:00Z"), ZoneOffset.UTC))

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

    /** 이메일 unique 제약만 흉내 내는 테스트용 저장소다. */
    private class InMemoryAdminAccountPort : AdminAccountPort {
        val rows = linkedMapOf<Long, AdminAccount>()
        val events = mutableListOf<Event>()

        override fun findAll(): List<AdminAccount> = rows.values.toList()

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

        override fun appendEvent(
            account: AdminAccount,
            action: AdminAccountAction,
            actor: String,
            now: OffsetDateTime,
        ) {
            events += Event(account.id, action, account.role, account.status, actor)
        }
    }
}

package kr.co.mate.mate_api.application.service.adminaccount

import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.CreateAdminAccountCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.IssueTemporaryPasswordCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.IssuedTemporaryPassword
import kr.co.mate.mate_api.application.port.input.adminaccount.UpdateAdminAccountCommand
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminCredentialPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminPasswordHasherPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminCredentialRules
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AdminAccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 관리자 계정의 추가·변경·임시 비밀번호 발급과 그 이력 기록을 한 거래로 묶는다. */
@Service
@Transactional(readOnly = true)
class AdminAccountService(
    private val accounts: AdminAccountPort,
    private val sessions: AdminSessionPort,
    private val credentials: AdminCredentialPort,
    private val passwords: AdminPasswordHasherPort,
    private val clock: Clock,
) : AdminAccountUseCase {
    override fun list(): List<AdminAccount> = accounts.findAll()

    @Transactional
    override fun create(command: CreateAdminAccountCommand): AdminAccount {
        val email = Email.of(command.email)
        val now = OffsetDateTime.now(clock)
        val created =
            accounts.insertIfAbsent(email.value, command.role, command.actor, now)
                ?: throw MateException(AdminAccountErrorCode.EMAIL_DUPLICATED)
        accounts.appendEvent(created, AdminAccountAction.CREATED, command.actor, now)
        return created
    }

    @Transactional
    override fun update(command: UpdateAdminAccountCommand): AdminAccount {
        if (command.role == null && command.status == null) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "role 또는 status 중 하나는 필요합니다.")
        }
        // 대상과 사용 중인 최고 관리자를 함께 잠근 뒤 세어야, 두 최고 관리자를 동시에 내리는 요청 중 하나가 거절된다.
        val locked = accounts.lockWithActiveSuperAdmins(command.adminAccountId)
        val current =
            locked.firstOrNull { it.id == command.adminAccountId }
                ?: throw MateException(AdminAccountErrorCode.NOT_FOUND)
        val next = current.copy(role = command.role ?: current.role, status = command.status ?: current.status)
        val actions =
            listOfNotNull(
                AdminAccountAction.ROLE_CHANGED.takeIf { next.role != current.role },
                AdminAccountAction.STATUS_CHANGED.takeIf { next.status != current.status },
            )
        if (actions.isEmpty()) return current
        if (current.isActiveSuperAdmin && !next.isActiveSuperAdmin && locked.count { it.isActiveSuperAdmin } == 1) {
            throw MateException(AdminAccountErrorCode.LAST_SUPER_ADMIN)
        }
        val now = OffsetDateTime.now(clock)
        val updated = accounts.update(current.id, next.role, next.status, now)
        // 사용 중지하면 열린 관리자 세션을 같은 거래에서 끝내, 나중에 다시 사용으로 바꿔도 옛 세션이 살아나지 않게 한다.
        if (updated.status == AdminAccountStatus.DISABLED && current.status != AdminAccountStatus.DISABLED) {
            sessions.revokeAllForAccount(updated.id, now)
        }
        actions.forEach { accounts.appendEvent(updated, it, command.actor, now) }
        return updated
    }

    @Transactional
    override fun issueTemporaryPassword(command: IssueTemporaryPasswordCommand): IssuedTemporaryPassword {
        // 계정을 공유 잠금으로 먼저 읽는다. 같은 계정을 바꾸는 거래(계정 잠금 → 세션)가 있으면 그 거래가 끝난 뒤의
        // 역할·상태로 이력을 남기고, 세션을 서로 반대 순서로 기다리다 막히지도 않는다.
        val account = accounts.findByIdForShare(command.adminAccountId) ?: throw MateException(AdminAccountErrorCode.NOT_FOUND)
        val temporaryPassword = passwords.generateTemporary()
        val passwordHash = passwords.hash(temporaryPassword)
        val now = OffsetDateTime.now(clock)
        val expiresAt = now.plus(AdminCredentialRules.TEMPORARY_PASSWORD_VALIDITY)
        credentials.saveTemporary(account.id, passwordHash, expiresAt, now)
        accounts.appendEvent(account, AdminAccountAction.TEMPORARY_PASSWORD_ISSUED, command.actor, now)
        // 비밀번호를 다시 발급하는 이유는 대개 "누가 알았을지 모른다"이므로, 이미 열린 로그인도 같은 거래에서 끝낸다.
        sessions.revokeAllForAccount(account.id, now)
        return IssuedTemporaryPassword(temporaryPassword, expiresAt)
    }
}

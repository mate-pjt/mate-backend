package kr.co.mate.mate_api.application.service.adminaccount

import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.CreateAdminAccountCommand
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AdminAccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 관리자 계정 추가와 그 이력 기록을 한 거래로 묶는다. */
@Service
@Transactional(readOnly = true)
class AdminAccountService(
    private val accounts: AdminAccountPort,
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
}

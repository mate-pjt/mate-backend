package kr.co.mate.mate_api.application.port.out.account

import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime

interface AccountPort {
    fun insert(command: AccountInsertCommand): AccountRecord

    fun findById(accountId: Long): AccountRecord?

    fun findByEmail(email: Email): AccountRecord?

    fun findByIdForUpdate(accountId: Long): AccountRecord?

    fun updateStatus(
        accountId: Long,
        expected: AccountStatus,
        next: AccountStatus,
        updatedAt: OffsetDateTime,
    ): Boolean
}

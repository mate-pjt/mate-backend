package kr.co.mate.mate_api.application.port.out.account.result

import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import java.time.OffsetDateTime

data class AccountRecord(
    val id: Long,
    val email: Email,
    val passwordHash: String,
    val name: String?,
    val mobilePhone: PhoneNumber?,
    val profileImageUrl: String?,
    val emailVerifiedAt: OffsetDateTime?,
    val twoFactorEnabled: Boolean,
    val status: AccountStatus,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val deletedAt: OffsetDateTime?,
)

package kr.co.mate.mate_api.application.port.out.account.command

import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import java.time.LocalDate
import java.time.OffsetDateTime

data class AccountInsertCommand(
    val email: Email,
    val name: String?,
    val mobilePhone: PhoneNumber?,
    val profileImageUrl: String?,
    val emailVerifiedAt: OffsetDateTime?,
    val twoFactorEnabled: Boolean,
    val status: AccountStatus,
    val createdAt: OffsetDateTime,
    val birthDate: LocalDate? = null,
) {
    /** 생년월일과 휴대폰을 포함한 소셜 가입 profile이 Account 저장 command logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "AccountInsertCommand(" +
            "email=$email, profile=[REDACTED], emailVerifiedAt=$emailVerifiedAt, " +
            "twoFactorEnabled=$twoFactorEnabled, status=$status, createdAt=$createdAt)"
}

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
) {
    /** DB에서 읽은 BCrypt 비밀번호 hash가 Account record logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "AccountRecord(" +
            "id=$id, email=$email, passwordHash=[REDACTED], name=$name, mobilePhone=$mobilePhone, " +
            "profileImageUrl=$profileImageUrl, emailVerifiedAt=$emailVerifiedAt, " +
            "twoFactorEnabled=$twoFactorEnabled, status=$status, createdAt=$createdAt, " +
            "updatedAt=$updatedAt, deletedAt=$deletedAt)"
}

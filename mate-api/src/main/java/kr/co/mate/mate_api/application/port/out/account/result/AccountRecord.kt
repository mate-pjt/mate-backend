package kr.co.mate.mate_api.application.port.out.account.result

import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import java.time.LocalDate
import java.time.OffsetDateTime

/** Account의 가입 이메일 snapshot과 profile을 전달하며 별도 알림 이메일의 인증 상태를 표현하지 않는다. */
data class AccountRecord(
    val id: Long,
    val email: Email,
    val name: String?,
    val mobilePhone: PhoneNumber?,
    val profileImageUrl: String?,
    val emailVerifiedAt: OffsetDateTime?,
    val twoFactorEnabled: Boolean,
    val status: AccountStatus,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val deletedAt: OffsetDateTime?,
    val birthDate: LocalDate? = null,
) {
    /** DB에서 읽은 소셜 가입 profile이 Account record logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "AccountRecord(" +
            "id=$id, email=$email, profile=[REDACTED], emailVerifiedAt=$emailVerifiedAt, " +
            "twoFactorEnabled=$twoFactorEnabled, status=$status, createdAt=$createdAt, " +
            "updatedAt=$updatedAt, deletedAt=$deletedAt)"
}

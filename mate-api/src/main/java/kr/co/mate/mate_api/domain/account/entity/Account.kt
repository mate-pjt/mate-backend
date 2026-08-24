package kr.co.mate.mate_api.domain.account.entity

import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.LocalDate
import java.time.OffsetDateTime

/** Google 가입 시점 이메일 snapshot과 사용자 profile을 보유하며 로그인 identity나 알림 수신 이메일을 소유하지 않는다. */
class Account(
    val email: Email,
    name: String? = null,
    val birthDate: LocalDate? = null,
    val mobilePhone: PhoneNumber? = null,
    profileImageUrl: String? = null,
    val emailVerifiedAt: OffsetDateTime? = null,
    val twoFactorEnabled: Boolean = false,
    status: AccountStatus = AccountStatus.ACTIVE,
) {
    val name: String? = normalizeOptional(name, "이름", MAX_NAME_LENGTH)
    val profileImageUrl: String? = normalizeOptional(profileImageUrl, "프로필 이미지 URL", MAX_PROFILE_IMAGE_URL_LENGTH)

    var status: AccountStatus = status
        private set

    fun changeStatus(next: AccountStatus) {
        status.requireTransitionTo(next)
        status = next
    }

    companion object {
        private const val MAX_NAME_LENGTH = 50
        private const val MAX_PROFILE_IMAGE_URL_LENGTH = 2048

        private fun normalizeOptional(
            value: String?,
            fieldName: String,
            maxLength: Int,
        ): String? {
            if (value == null) {
                return null
            }

            val normalized = value.trim()
            if (normalized.isEmpty() || normalized.length > maxLength || normalized.any(Char::isISOControl)) {
                throw invalidInput("$fieldName 값은 1자 이상 ${maxLength}자 이하여야 합니다.")
            }
            return normalized
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}

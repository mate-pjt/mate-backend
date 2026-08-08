package kr.co.mate.mate_api.domain.account.entity

import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

class Account(
    val email: Email,
    passwordHash: String,
    name: String? = null,
    val mobilePhone: PhoneNumber? = null,
    profileImageUrl: String? = null,
    val emailVerifiedAt: OffsetDateTime? = null,
    val twoFactorEnabled: Boolean = false,
    status: AccountStatus = AccountStatus.ACTIVE,
) {
    val passwordHash: String = validatePasswordHash(passwordHash)
    val name: String? = normalizeOptional(name, "이름", MAX_NAME_LENGTH)
    val profileImageUrl: String? = normalizeOptional(profileImageUrl, "프로필 이미지 URL", MAX_PROFILE_IMAGE_URL_LENGTH)

    var status: AccountStatus = status
        private set

    fun changeStatus(next: AccountStatus) {
        status.requireTransitionTo(next)
        status = next
    }

    companion object {
        private const val MAX_PASSWORD_HASH_LENGTH = 255
        private const val MAX_NAME_LENGTH = 20
        private const val MAX_PROFILE_IMAGE_URL_LENGTH = 255

        private fun validatePasswordHash(value: String): String {
            if (value.isBlank() || value.length > MAX_PASSWORD_HASH_LENGTH) {
                throw invalidInput("비밀번호 해시는 공백이 아니며 255자 이하여야 합니다.")
            }
            return value
        }

        private fun normalizeOptional(
            value: String?,
            fieldName: String,
            maxLength: Int,
        ): String? {
            if (value == null) {
                return null
            }

            val normalized = value.trim()
            if (normalized.isEmpty() || normalized.length > maxLength) {
                throw invalidInput("$fieldName 값은 1자 이상 ${maxLength}자 이하여야 합니다.")
            }
            return normalized
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}

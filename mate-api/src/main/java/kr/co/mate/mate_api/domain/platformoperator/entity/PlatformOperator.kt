package kr.co.mate.mate_api.domain.platformoperator.entity

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.util.Locale

class PlatformOperator(
    loginId: String,
    passwordHash: String,
    name: String,
) {
    val loginId: String = normalizeLoginId(loginId)
    val passwordHash: String = validatePasswordHash(passwordHash)
    val name: String = normalizeName(name)

    companion object {
        private const val MAX_LOGIN_ID_LENGTH = 100
        private const val MAX_PASSWORD_HASH_LENGTH = 255
        private const val MAX_NAME_LENGTH = 50

        fun normalizeLoginId(rawLoginId: String): String {
            val normalized = rawLoginId.trim().lowercase(Locale.ROOT)
            if (normalized.isBlank() || normalized.length > MAX_LOGIN_ID_LENGTH) {
                throw invalidInput("운영자 로그인 ID는 1자 이상 100자 이하여야 합니다.")
            }
            return normalized
        }

        private fun validatePasswordHash(value: String): String {
            if (value.isBlank() || value.length > MAX_PASSWORD_HASH_LENGTH) {
                throw invalidInput("운영자 비밀번호 해시는 공백이 아니며 255자 이하여야 합니다.")
            }
            return value
        }

        private fun normalizeName(value: String): String {
            val normalized = value.trim()
            if (normalized.isEmpty() || normalized.length > MAX_NAME_LENGTH) {
                throw invalidInput("운영자 이름은 1자 이상 50자 이하여야 합니다.")
            }
            return normalized
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}

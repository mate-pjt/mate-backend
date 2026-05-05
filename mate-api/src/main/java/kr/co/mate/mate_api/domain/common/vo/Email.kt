package kr.co.mate.mate_api.domain.common.vo

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.util.Locale
import java.util.regex.Pattern

@Embeddable
class Email(
    @Column(name = "email", nullable = false, unique = true, length = 100)
    val value: String,
) {
    companion object {
        private val EMAIL_PATTERN = Pattern.compile("^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}\$")

        fun of(rawValue: String?): Email {
            if (rawValue.isNullOrBlank()) {
                throw invalidInput("이메일은 필수입니다.")
            }

            val normalized = rawValue.trim().lowercase(Locale.ROOT)
            if (!EMAIL_PATTERN.matcher(normalized).matches()) {
                throw invalidInput("유효하지 않은 이메일 형식입니다.")
            }

            return Email(normalized)
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }

    fun localPart(): String = value.substringBefore('@')

    fun domain(): String = value.substringAfter('@')

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as Email
        return value == other.value
    }

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = value
}

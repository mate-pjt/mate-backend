package kr.co.mate.mate_api.domain.common.vo

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.util.regex.Pattern

@Embeddable
class PhoneNumber(
    @Column(name = "phone", nullable = false, length = 20)
    val value: String,
) {
    companion object {
        private val KOREAN_PHONE = Pattern.compile("^(010\\d{8}|02\\d{7,8}|0[3-6]\\d{8,9})$")

        fun of(rawValue: String?): PhoneNumber {
            if (rawValue.isNullOrBlank()) {
                throw invalidInput("전화번호는 필수입니다.")
            }

            val stripped = rawValue.replace(Regex("[\\-\\s]"), "")
            if (!KOREAN_PHONE.matcher(stripped).matches()) {
                throw invalidInput("유효하지 않은 전화번호 형식입니다.")
            }

            return PhoneNumber(stripped)
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }

    fun formatted(): String =
        if (value.startsWith("02")) {
            if (value.length == 9) {
                "${value.substring(0, 2)}-${value.substring(2, 5)}-${value.substring(5)}"
            } else {
                "${value.substring(0, 2)}-${value.substring(2, 6)}-${value.substring(6)}"
            }
        } else {
            "${value.substring(0, 3)}-${value.substring(3, 7)}-${value.substring(7)}"
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as PhoneNumber
        return value == other.value
    }

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = formatted()
}

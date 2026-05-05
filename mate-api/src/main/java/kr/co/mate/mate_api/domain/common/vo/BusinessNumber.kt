package kr.co.mate.mate_api.domain.common.vo

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.util.regex.Pattern

@Embeddable
class BusinessNumber(
    @Column(name = "business_number", nullable = false, unique = true, length = 10)
    val value: String,
) {
    companion object {
        private val DIGITS_ONLY = Pattern.compile("\\d{10}")
        private val WEIGHTS = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)

        fun of(rawValue: String?): BusinessNumber {
            if (rawValue.isNullOrBlank()) {
                throw invalidInput("사업자등록번호는 필수입니다.")
            }

            val stripped = rawValue.replace("-", "")
            if (!DIGITS_ONLY.matcher(stripped).matches()) {
                throw invalidInput("사업자등록번호는 10자리 숫자여야 합니다.")
            }
            if (!passModulus10(stripped)) {
                throw invalidInput("유효하지 않은 사업자등록번호입니다.")
            }

            return BusinessNumber(stripped)
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

        private fun passModulus10(number: String): Boolean {
            var sum = 0
            for (i in 0..8) {
                sum += (number[i] - '0') * WEIGHTS[i]
            }
            sum += ((number[8] - '0') * 5) / 10
            val remainder = (10 - (sum % 10)) % 10
            return remainder == (number[9] - '0')
        }
    }

    fun formatted(): String = "${value.substring(0, 3)}-${value.substring(3, 5)}-${value.substring(5)}"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as BusinessNumber
        return value == other.value
    }

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = formatted()
}

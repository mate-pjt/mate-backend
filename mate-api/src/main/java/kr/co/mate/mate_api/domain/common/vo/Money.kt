package kr.co.mate.mate_api.domain.common.vo

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.math.BigDecimal
import java.math.RoundingMode

class Money private constructor(
    val amount: BigDecimal,
) {
    fun longValue(): Long = amount.toLong()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as Money
        return amount == other.amount
    }

    override fun hashCode(): Int = amount.hashCode()

    override fun toString(): String = amount.toString()

    companion object {
        private const val SCALE = 2

        val ZERO = wons(0L)

        @JvmStatic
        fun wons(amount: Long): Money = Money(normalize(BigDecimal.valueOf(amount)))

        @JvmStatic
        fun wons(amount: BigDecimal): Money = Money(normalize(amount))

        private fun normalize(amount: BigDecimal): BigDecimal {
            val scaled =
                try {
                    amount.setScale(SCALE, RoundingMode.UNNECESSARY)
                } catch (exception: ArithmeticException) {
                    throw invalidInput("금액은 소수점 둘째 자리까지만 허용됩니다.")
                }

            if (scaled.stripTrailingZeros().scale() > 0) {
                throw invalidInput("금액은 원 단위로 입력해야 합니다.")
            }

            return scaled
        }

        private fun invalidInput(message: String): MateException =
            MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                message,
            )
    }
}

// 코틀린스러운 확장 프로퍼티 (예: 1000L.wons)
val Long.wons: Money get() = Money.wons(this)
val Int.wons: Money get() = Money.wons(this.toLong())

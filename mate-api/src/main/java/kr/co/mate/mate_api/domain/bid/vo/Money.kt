package kr.co.mate.mate_api.domain.bid.vo

import java.math.BigDecimal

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
        val ZERO = wons(0L)

        @JvmStatic
        fun wons(amount: Long): Money = Money(BigDecimal.valueOf(amount))

        @JvmStatic
        fun wons(amount: BigDecimal): Money = Money(amount)
    }
}

// 코틀린스러운 확장 프로퍼티 (예: 1000L.wons)
val Long.wons: Money get() = Money.wons(this)
val Int.wons: Money get() = Money.wons(this.toLong())

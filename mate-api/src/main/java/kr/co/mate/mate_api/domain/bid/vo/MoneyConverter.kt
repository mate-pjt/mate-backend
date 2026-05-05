package kr.co.mate.mate_api.domain.bid.vo

import jakarta.persistence.AttributeConverter
import jakarta.persistence.Converter

@Converter(autoApply = true)
class MoneyConverter : AttributeConverter<Money, Long> {
    override fun convertToDatabaseColumn(money: Money?): Long? = money?.longValue()

    override fun convertToEntityAttribute(amount: Long?): Money? = amount?.wons
}

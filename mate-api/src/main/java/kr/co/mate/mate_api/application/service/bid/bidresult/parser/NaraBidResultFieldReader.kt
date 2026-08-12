package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** 공식 응답의 scalar 필드를 타입과 길이 계약에 맞게 읽는다. */
@Component
class NaraBidResultFieldReader {
    fun requiredText(
        item: JsonNode,
        field: String,
        maxLength: Int,
    ): String = optionalText(item, field, maxLength) ?: invalid(MISSING_FIELD, field, "$field 값이 없습니다.")

    fun optionalText(
        item: JsonNode,
        field: String,
        maxLength: Int,
    ): String? {
        val value = scalarText(item, field)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (value.length > maxLength) invalid(VALUE_TOO_LONG, field, "$field 길이는 $maxLength 이하여야 합니다.")
        return value
    }

    fun requiredNonNegativeInt(
        item: JsonNode,
        field: String,
    ): Int = optionalNonNegativeInt(item, field) ?: invalid(MISSING_FIELD, field, "$field 값이 없습니다.")

    fun optionalNonNegativeInt(
        item: JsonNode,
        field: String,
    ): Int? {
        val value = scalarText(item, field)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return value.replace(",", "").toIntOrNull()?.takeIf { it >= 0 }
            ?: invalid(INVALID_NUMBER, field, "$field 값은 0 이상의 정수여야 합니다.")
    }

    fun requiredDecimal(
        item: JsonNode,
        field: String,
    ): BigDecimal = optionalDecimal(item, field) ?: invalid(MISSING_FIELD, field, "$field 값이 없습니다.")

    fun requiredNonNegativeDecimal(
        item: JsonNode,
        field: String,
    ): BigDecimal = optionalNonNegativeDecimal(item, field) ?: invalid(MISSING_FIELD, field, "$field 값이 없습니다.")

    fun optionalDecimal(
        item: JsonNode,
        field: String,
    ): BigDecimal? {
        val value = scalarText(item, field)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return value.replace(",", "").toBigDecimalOrNull()
            ?: invalid(INVALID_NUMBER, field, "$field 값은 숫자여야 합니다.")
    }

    fun optionalNonNegativeDecimal(
        item: JsonNode,
        field: String,
    ): BigDecimal? {
        val value = optionalDecimal(item, field) ?: return null
        if (value.signum() < 0) invalid(INVALID_NUMBER, field, "$field 값은 0 이상이어야 합니다.")
        return value
    }

    fun requiredDateTime(
        item: JsonNode,
        field: String,
    ): OffsetDateTime = optionalDateTime(item, field) ?: invalid(MISSING_FIELD, field, "$field 값이 없습니다.")

    fun optionalDateTime(
        item: JsonNode,
        field: String,
    ): OffsetDateTime? {
        val value = scalarText(item, field)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val normalized = value.replace(WHITESPACE, " ")
        return try {
            LocalDateTime.parse(normalized, DATE_TIME_FORMATTER).atZone(NARA_ZONE).toOffsetDateTime()
        } catch (_: DateTimeParseException) {
            invalid(INVALID_DATE_TIME, field, "$field 값을 yyyy-MM-dd HH:mm:ss 시각으로 해석할 수 없습니다.")
        }
    }

    fun optionalDate(
        item: JsonNode,
        field: String,
    ): LocalDate? {
        val value = scalarText(item, field)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return try {
            LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE)
        } catch (_: DateTimeParseException) {
            invalid(INVALID_DATE_TIME, field, "$field 값을 yyyy-MM-dd 날짜로 해석할 수 없습니다.")
        }
    }

    fun requiredYn(
        item: JsonNode,
        field: String,
    ): Boolean =
        when (requiredText(item, field, 1).uppercase()) {
            "Y" -> true
            "N" -> false
            else -> invalid(INVALID_YN, field, "$field 값은 Y 또는 N이어야 합니다.")
        }

    private fun scalarText(
        item: JsonNode,
        field: String,
    ): String? {
        val node = item.path(field)
        if (node.isMissingNode || node.isNull) return null
        return when {
            node.isString -> node.stringValue()
            node.isNumber -> node.numberValue().toString()
            else -> invalid(INVALID_FIELD_TYPE, field, "$field 값은 문자열 또는 숫자여야 합니다.")
        }
    }

    private fun invalid(
        errorCode: NaraBidResultParseErrorCode,
        errorField: String,
        message: String,
    ): Nothing = throw NaraBidResultItemParseException(errorCode, errorField, message)

    private companion object {
        val NARA_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        val DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val WHITESPACE = Regex("\\s+")

        val MISSING_FIELD = NaraBidResultParseErrorCode.MISSING_FIELD
        val INVALID_FIELD_TYPE = NaraBidResultParseErrorCode.INVALID_FIELD_TYPE
        val INVALID_NUMBER = NaraBidResultParseErrorCode.INVALID_NUMBER
        val INVALID_DATE_TIME = NaraBidResultParseErrorCode.INVALID_DATE_TIME
        val INVALID_YN = NaraBidResultParseErrorCode.INVALID_YN
        val VALUE_TOO_LONG = NaraBidResultParseErrorCode.VALUE_TOO_LONG
    }
}

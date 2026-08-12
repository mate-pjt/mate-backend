package kr.co.mate.mate_api.application.service.bid.bidresult.job

import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime

/** 정규화된 값의 타입과 경계를 보존해 안정된 SHA-256 fingerprint를 만든다. */
@Component
class BidNoticeResultContentFingerprint {
    fun create(values: List<Any?>): String {
        val canonical = buildString { appendValues(values) }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun StringBuilder.appendValues(values: List<Any?>) {
        append("L").append(values.size).append(':')
        values.forEach { value -> appendValue(value) }
    }

    private fun StringBuilder.appendValue(value: Any?) {
        when (value) {
            null -> append("N;")
            is String -> appendToken("S", value)
            is BigDecimal -> appendToken("D", value.stripTrailingZeros().toPlainString())
            is OffsetDateTime -> appendToken("T", value.toInstant().toString())
            is LocalDate -> appendToken("A", value.toString())
            is Int -> appendToken("I", value.toString())
            is Long -> appendToken("J", value.toString())
            is Boolean -> appendToken("B", if (value) "1" else "0")
            is Enum<*> -> appendToken("E", "${value::class.qualifiedName}:${value.name}")
            is List<*> -> appendValues(value)
            else -> error("BID_RESULT fingerprint가 지원하지 않는 타입입니다. type=${value::class.qualifiedName}")
        }
    }

    private fun StringBuilder.appendToken(
        type: String,
        value: String,
    ) {
        append(type)
            .append(value.length)
            .append(':')
            .append(value)
            .append(';')
    }
}

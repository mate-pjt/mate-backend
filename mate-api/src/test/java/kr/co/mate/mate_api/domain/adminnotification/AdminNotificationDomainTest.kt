package kr.co.mate.mate_api.domain.adminnotification

import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

class AdminNotificationDomainTest {
    @ParameterizedTest
    @CsvSource("title,300", "body,5000", "name,100", "path,1000")
    fun content_codePointLimits_acceptBoundaryAndRejectNext(
        field: String,
        maximum: Int,
    ) {
        fun value(length: Int): String = if (field == "path") "/" + "😀".repeat(length - 1) else "😀".repeat(length)

        fun create(text: String): String =
            when (field) {
                "title" -> AdminNotificationContent(text, "본문").title
                "body" -> AdminNotificationContent("제목", text).body
                "name" -> AdminNotificationTemplate(text, AdminNotificationContent("제목", "본문")).name
                else -> requireNotNull(AdminNotificationContent("제목", "본문", text).actionPath)
            }
        assertThat(create(value(1))).isEqualTo(value(1))
        assertThat(create(value(maximum))).isEqualTo(value(maximum))
        invalid { create(value(maximum + 1)) }
        invalid { create("") }
        invalid { create(" \t\n\u3000") }
    }

    @Test
    fun content_normalization_preservesPlainBodyAndTrimsUnicodeEdges() {
        val content = AdminNotificationContent("\u00a0 한글😀 \u3000", " \r\n첫 줄\r\n둘\t째 <b>평문</b> \u2003", " /notice?q=한글#내용 ")
        assertThat(content.title).isEqualTo("한글😀")
        assertThat(content.body).isEqualTo("첫 줄\n둘\t째 <b>평문</b>")
        assertThat(content.actionPath).isEqualTo("/notice?q=한글#내용")
        assertThat(AdminNotificationContent("제목", "본문").actionPath).isNull()
        assertThat(AdminNotificationContent("제목", "본문", "/").actionPath).isEqualTo("/")
    }

    @ParameterizedTest
    @ValueSource(strings = ["\u0000", "\uD800", "\uDC00", "\uD800x", "x\uDC00"])
    fun content_invalidUnicode_rejectsBeforeTrimming(value: String) {
        invalid { AdminNotificationContent(value + "제목", "본문") }
        invalid { AdminNotificationContent("제목", "본문" + value) }
        invalid { AdminNotificationContent("제목", "본문", "/" + value) }
        invalid { AdminNotificationTemplate("이름" + value, AdminNotificationContent("제목", "본문")) }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 8, 11, 12, 13, 31, 127, 128, 159])
    fun content_internalControls_rejectsTitleAndBody(code: Int) {
        invalid { AdminNotificationContent("앞${code.toChar()}뒤", "본문") }
        invalid { AdminNotificationContent("제목", "앞${code.toChar()}뒤") }
    }

    @ParameterizedTest
    @ValueSource(strings = ["\n", "\t", "\u2028", "\u2029"])
    fun title_lineSeparators_rejectsInternalValue(separator: String) {
        invalid { AdminNotificationContent("앞${separator}뒤", "본문") }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://example.test", "//example.test", "/\\example.test", "/x://y", "/x y", "/x\ty", "/x\ny",
            "/x\u00a0y", "/x\u2028y", "/x\u0085y", "/%2fhost", "/%5Chost", "/%252Fhost", "/%25255cfoo",
        ],
    )
    fun path_externalEncodedOrWhitespace_rejects(path: String) {
        invalid { AdminNotificationContent("제목", "본문", path) }
    }

    @Test
    fun target_idCombinations_acceptsExactlyOneMode() {
        val ids = listOf(null, Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE)
        for (type in AdminNotificationTargetType.entries) {
            for (company in ids) {
                for (account in ids) {
                    val valid =
                        when (type) {
                            AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS -> company == null && account == null
                            AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS -> company in listOf(1L, Long.MAX_VALUE) && account == null
                            AdminNotificationTargetType.ACCOUNT -> account in listOf(1L, Long.MAX_VALUE) && company == null
                        }
                    if (valid) {
                        val result = AdminNotificationTarget(type, company, account)
                        assertThat(result.type).isEqualTo(type)
                        assertThat(result.companyId).isEqualTo(company)
                        assertThat(result.accountId).isEqualTo(account)
                    } else {
                        invalid { AdminNotificationTarget(type, company, account) }
                    }
                }
            }
        }
    }

    @Test
    fun referenceAndActor_invalidIds_rejectsAndAllowsUnknownOperator() {
        for (id in listOf(Long.MIN_VALUE, -1L, 0L)) {
            invalid { AdminNotificationTemplateReference(id, 1) }
            invalid { AdminNotificationTemplateReference(1, id) }
            invalid { AdminNotificationActor("internal-api", id) }
        }
        invalid { AdminNotificationActor(" \t", null) }
        assertThat(AdminNotificationActor("internal-api", null).operatorId).isNull()
        assertThat(AdminNotificationTemplateReference(Long.MAX_VALUE, Long.MAX_VALUE).templateId).isEqualTo(Long.MAX_VALUE)
    }

    @ParameterizedTest
    @CsvSource("1,30", "2,60", "3,120", "4,240")
    fun retry_attemptWithinRound_returnsExactDelay(
        attempt: Int,
        seconds: Long,
    ) {
        assertThat(AdminNotificationRetryPolicy.delayAfterFailure(attempt)).isEqualTo(Duration.ofSeconds(seconds))
    }

    @Test
    fun retry_lastAttempt_stopsAutomaticRetry() {
        assertThat(AdminNotificationRetryPolicy.delayAfterFailure(5)).isNull()
        assertThatThrownBy { AdminNotificationRetryPolicy.delayAfterFailure(0) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { AdminNotificationRetryPolicy.delayAfterFailure(6) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun invalid(action: () -> Unit) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AdminNotificationErrorCode.INVALID_INPUT)
        }
    }
}

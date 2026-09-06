package kr.co.mate.mate_api.domain.biddeadlinereminder

import kr.co.mate.mate_api.global.exception.BidDeadlineReminderErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidDeadlineReminderDomainTest {
    private val deadline = OffsetDateTime.parse("2026-09-05T15:00:00+09:00")
    private val scheduled = deadline.minusMinutes(30)

    @ParameterizedTest
    @CsvSource("3,DAY,4320", "6,DAY,8640", "5,HOUR,300", "10,MINUTE,10", "1,DAY,1440", "24,HOUR,1440")
    fun interval_supportedValues_preserveDisplayAndExactMinutes(
        value: Long,
        unit: BidDeadlineReminderUnit,
        minutes: Int,
    ) {
        val interval = BidDeadlineReminderInterval.of(value, unit)
        assertThat(interval.value).isEqualTo(value.toInt())
        assertThat(interval.unit).isEqualTo(unit)
        assertThat(interval.offsetMinutes).isEqualTo(minutes)
    }

    @ParameterizedTest
    @CsvSource("1491308,DAY,2147483520", "35791394,HOUR,2147483640", "2147483647,MINUTE,2147483647")
    fun interval_storageBoundary_acceptsMaximumAndRejectsNext(
        value: Long,
        unit: BidDeadlineReminderUnit,
        minutes: Int,
    ) {
        assertThat(BidDeadlineReminderInterval.of(value, unit).offsetMinutes).isEqualTo(minutes)
        assertInvalid(value + 1, unit)
    }

    @Test
    fun interval_nonpositiveAndExtremeInputs_failWithBusinessCode() {
        for (unit in BidDeadlineReminderUnit.entries) {
            for (value in listOf(Long.MIN_VALUE, -1L, 0L, 2147483648L, Long.MAX_VALUE)) {
                assertInvalid(value, unit)
            }
        }
    }

    @ParameterizedTest
    @CsvSource("-1,false", "0,true", "1,true", "1799999999999,true", "1800000000000,false", "1800000000001,false")
    fun due_scheduledAndDeadlineBoundaries_areHalfOpen(
        nanos: Long,
        expected: Boolean,
    ) {
        assertThat(BidDeadlineReminderEligibilityPolicy.isDue(deadline, scheduled, scheduled, 30, scheduled.plusNanos(nanos)))
            .isEqualTo(expected)
    }

    @Test
    fun due_eachEffectiveBasis_lateValuePreventsRetroactiveDelivery() {
        assertThat(BidDeadlineReminderEligibilityPolicy.isDue(deadline, scheduled.plusNanos(1), scheduled, 30, deadline.minusNanos(1)))
            .isFalse()
        assertThat(BidDeadlineReminderEligibilityPolicy.isDue(deadline, scheduled, scheduled.plusNanos(1), 30, deadline.minusNanos(1)))
            .isFalse()
        assertThat(BidDeadlineReminderEligibilityPolicy.isDue(null, scheduled, scheduled, 30, scheduled)).isFalse()
        assertThat(BidDeadlineReminderEligibilityPolicy.isDue(deadline, null, scheduled, 30, scheduled)).isFalse()
    }

    @Test
    fun due_sameInstantInDifferentOffsets_keepsEligibility() {
        assertThat(
            BidDeadlineReminderEligibilityPolicy.isDue(
                deadline.withOffsetSameInstant(ZoneOffset.UTC),
                scheduled,
                scheduled.withOffsetSameInstant(ZoneOffset.ofHours(-5)),
                30,
                scheduled.withOffsetSameInstant(ZoneOffset.UTC),
            ),
        ).isTrue()
    }

    @Test
    fun message_longUnicodeAndControlCharacters_preservesSafeSnapshotsAndAbsoluteDeadline() {
        val message =
            BidDeadlineReminderMessage.create(
                176,
                "공고\u0000\t\n" + "🏗한".repeat(3000),
                deadline.withOffsetSameInstant(ZoneOffset.UTC),
                BidDeadlineReminderInterval.of(30, BidDeadlineReminderUnit.MINUTE),
            )
        assertThat(message.title.codePointCount(0, message.title.length)).isEqualTo(300)
        assertThat(message.body.codePointCount(0, message.body.length)).isLessThanOrEqualTo(5000)
        assertThat(message.title).startsWith("입찰 마감 사전 안내: 공고   ")
        assertThat(message.body)
            .contains("입찰 마감: 2026-09-05T15:00:00+09:00", "알림 기준: 30분 전")
            .doesNotContain("남았습니다", "\u0000", "\t")
        assertThat(message.actionPath).isEqualTo("/bid-notices/176")
        for (value in listOf(message.title, message.body)) {
            assertThat(value.codePoints().toArray().any { it in 0xD800..0xDFFF }).isFalse()
        }
    }

    @ParameterizedTest
    @CsvSource("DAY,일", "HOUR,시간", "MINUTE,분")
    fun message_displayUnits_keepTheAbsoluteDeadline(
        unit: BidDeadlineReminderUnit,
        label: String,
    ) {
        val message = BidDeadlineReminderMessage.create(176, "작은 공고", deadline, BidDeadlineReminderInterval.of(1, unit))
        assertThat(message.title).isEqualTo("입찰 마감 사전 안내: 작은 공고")
        assertThat(message.body).isEqualTo("작은 공고\n입찰 마감: 2026-09-05T15:00:00+09:00\n알림 기준: 1$label 전")
    }

    private fun assertInvalid(
        value: Long,
        unit: BidDeadlineReminderUnit,
    ) {
        assertThatThrownBy { BidDeadlineReminderInterval.of(value, unit) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(BidDeadlineReminderErrorCode.INVALID_INTERVAL)
            }
    }
}

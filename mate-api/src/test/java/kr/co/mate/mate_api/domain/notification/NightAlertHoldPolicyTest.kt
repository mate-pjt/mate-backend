package kr.co.mate.mate_api.domain.notification

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.OffsetDateTime

class NightAlertHoldPolicyTest {
    @ParameterizedTest(name = "{0} 생성 알림은 {1}까지 보류")
    @CsvSource(
        "2026-12-04T20:59:59+09:00, ",
        "2026-12-04T21:00:00+09:00, 2026-12-05T09:00+09:00",
        "2026-12-04T23:59:59+09:00, 2026-12-05T09:00+09:00",
        "2026-12-05T00:00:00+09:00, 2026-12-05T09:00+09:00",
        "2026-12-05T08:59:59+09:00, 2026-12-05T09:00+09:00",
        "2026-12-05T09:00:00+09:00, ",
        "2026-12-31T22:00:00+09:00, 2027-01-01T09:00+09:00",
    )
    fun `한국 시각 21시부터 다음 날 9시 전까지 생긴 알림만 다음 9시까지 보류한다`(
        createdAt: String,
        expected: String?,
    ) {
        val actual = NightAlertHoldPolicy.holdUntil(OffsetDateTime.parse(createdAt))

        assertThat(actual?.toInstant()).isEqualTo(expected?.let { OffsetDateTime.parse(it).toInstant() })
    }

    @ParameterizedTest
    @CsvSource(
        // UTC 12:00 = KST 21:00, UTC 23:59 = 다음 날 KST 08:59, UTC 00:00 = KST 09:00
        "2026-12-04T12:00:00Z, 2026-12-05T00:00:00Z",
        "2026-12-04T23:59:00Z, 2026-12-05T00:00:00Z",
        "2026-12-05T00:00:00Z, ",
    )
    fun `서버 시각의 offset과 무관하게 한국 시각으로 판단한다`(
        createdAt: String,
        expected: String?,
    ) {
        val actual = NightAlertHoldPolicy.holdUntil(OffsetDateTime.parse(createdAt))

        assertThat(actual?.toInstant()).isEqualTo(expected?.let { OffsetDateTime.parse(it).toInstant() })
    }
}

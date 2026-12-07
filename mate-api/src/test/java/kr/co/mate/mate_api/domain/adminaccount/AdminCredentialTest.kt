package kr.co.mate.mate_api.domain.adminaccount

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AdminCredentialTest {
    private val utcNow = OffsetDateTime.parse("2026-12-06T00:00:00Z")

    /** 같은 순간을 KST(+09:00)로 적은 값이다. compareTo는 이 둘을 다르게 본다. */
    private val sameInstantKst = utcNow.withOffsetSameInstant(ZoneOffset.ofHours(9))

    @Test
    fun `만료 시각과 같은 순간이면 시간대가 달라도 만료로 본다`() {
        val credential = AdminCredential(1, "hash", AdminPasswordKind.TEMPORARY, sameInstantKst, 0, null)

        assertThat(credential.isTemporaryExpired(utcNow)).isTrue()
    }

    @Test
    fun `잠금 끝 시각과 같은 순간이면 시간대가 달라도 잠금이 끝나 0부터 다시 센다`() {
        val credential = AdminCredential(1, "hash", AdminPasswordKind.PERMANENT, null, 5, sameInstantKst)

        assertThat(credential.isLocked(utcNow)).isFalse()
        assertThat(credential.afterFailure(utcNow, 5, Duration.ofMinutes(15)).failedAttemptCount).isEqualTo(1)
    }
}

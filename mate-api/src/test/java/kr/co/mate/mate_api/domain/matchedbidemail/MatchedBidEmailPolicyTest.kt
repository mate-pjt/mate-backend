package kr.co.mate.mate_api.domain.matchedbidemail

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDate

class MatchedBidEmailPolicyTest {
    private val window = MatchedBidEmailWindow(LocalDate.of(2026, 9, 6))
    private val policy = MatchedBidEmailRetryPolicy()

    @Test
    fun `KST0830 반개구간과 최신 회차는 복구 시각에도 바뀌지 않는다`() {
        assertThat(window.start).isEqualTo(Instant.parse("2026-09-04T23:30:00Z"))
        assertThat(window.end).isEqualTo(Instant.parse("2026-09-05T23:30:00Z"))
        assertThat(window.contains(window.start)).isTrue()
        assertThat(window.contains(window.start.minusNanos(1))).isFalse()
        assertThat(window.contains(window.end.minusNanos(1))).isTrue()
        assertThat(window.contains(window.end)).isFalse()
        assertThat(MatchedBidEmailWindow.latestAt(window.end.minusNanos(1)).deliveryDate).isEqualTo(window.deliveryDate.minusDays(1))
        assertThat(MatchedBidEmailWindow.latestAt(window.end)).isEqualTo(window)
        assertThat(MatchedBidEmailWindow.latestAt(window.end.plusSeconds(1800))).isEqualTo(window)
        assertThat(window.canStartAt(window.end.minusNanos(1))).isFalse()
        assertThat(window.canStartAt(window.end)).isTrue()
        assertThat(window.canStartAt(window.expiresAt)).isFalse()
        assertThat(
            MatchedBidEmailWindow.latestAt(window.end.plusSeconds(3 * 86400)).deliveryDate,
        ).isEqualTo(window.deliveryDate.plusDays(3))
    }

    @Test
    fun `명확한 일시 미접수만 30초 2분 뒤 최대3회이며 다음 회차 경계는 넘지 않는다`() {
        val now = window.end.plusSeconds(60)
        assertThat(policy.decide(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, 1, now, window))
            .isEqualTo(MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.RETRY_WAIT, now.plusSeconds(30)))
        assertThat(policy.decide(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, 2, now, window).nextAttemptAt)
            .isEqualTo(now.plusSeconds(120))
        assertThat(policy.decide(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, 3, now, window).status)
            .isEqualTo(MatchedBidEmailJobStatus.FAILED)
        assertThat(policy.decide(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, 1, window.expiresAt.minusSeconds(30), window).status)
            .isEqualTo(MatchedBidEmailJobStatus.FAILED)
        assertThrows<IllegalArgumentException> { policy.decide(MatchedBidEmailSendOutcome.UNKNOWN, 0, now, window) }
        assertThrows<IllegalArgumentException> { policy.decide(MatchedBidEmailSendOutcome.UNKNOWN, 4, now, window) }
    }

    @Test
    fun `접수 성공과 불명확 및 영구 미접수는 자동 재시도하지 않는다`() {
        mapOf(
            MatchedBidEmailSendOutcome.ACCEPTED to MatchedBidEmailJobStatus.SENT,
            MatchedBidEmailSendOutcome.UNKNOWN to MatchedBidEmailJobStatus.UNKNOWN,
            MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED to MatchedBidEmailJobStatus.FAILED,
        ).forEach { (outcome, expected) ->
            val decision = policy.decide(outcome, 1, window.expiresAt, window)
            assertThat(decision.status).isEqualTo(expected)
            assertThat(decision.nextAttemptAt).isNull()
        }
        assertThat(MatchedBidEmailJobStatus.SENDING.canTransitionTo(MatchedBidEmailJobStatus.CLAIMED)).isFalse()
        assertThat(MatchedBidEmailJobStatus.UNKNOWN.canTransitionTo(MatchedBidEmailJobStatus.RETRY_WAIT)).isFalse()
        assertThat(MatchedBidEmailJobStatus.UNKNOWN.canTransitionTo(MatchedBidEmailJobStatus.SENT)).isTrue()
        assertThat(MatchedBidEmailJobStatus.SENT.canTransitionTo(MatchedBidEmailJobStatus.CLAIMED)).isFalse()
        assertThat(MatchedBidEmailJobStatus.CLAIMED.canTransitionTo(MatchedBidEmailJobStatus.CLAIMED)).isTrue()
    }
}

package kr.co.mate.mate_api.adapter.out.airflow

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class AirflowRequestDeadlineTest {
    @Test
    fun `remaining budget includes exact boundary and nested issuance cannot extend parent`() {
        var nanos = 10L
        val deadline = AirflowRequestDeadline.after(Duration.ofSeconds(15)) { nanos }
        nanos += Duration.ofSeconds(14).toNanos()
        val issuance = deadline.limitedTo(Duration.ofSeconds(3))
        assertThat(issuance.remainingDuration()).isEqualTo(Duration.ofSeconds(1))
        nanos += Duration.ofSeconds(1).toNanos()
        assertThat(deadline.remainingNanos()).isZero()
        assertThat(assertThrows<AirflowAuthException> { issuance.remainingDuration() }.failure).isEqualTo(AirflowAuthFailure.TRANSIENT)
    }

    @Test
    fun `monotonic counter wrap preserves elapsed time`() {
        var nanos = Long.MAX_VALUE - 5
        val deadline = AirflowRequestDeadline.after(Duration.ofNanos(10)) { nanos }
        nanos = Long.MIN_VALUE + 1
        assertThat(deadline.remainingNanos()).isEqualTo(3)
        nanos += 4
        assertThat(deadline.remainingNanos()).isZero()
    }
}

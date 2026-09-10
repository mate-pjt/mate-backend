package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class CompanyMergeWriteTimeTest {
    @Test
    fun `lagging request cannot precede persisted microsecond instant across offsets`() {
        val stored = OffsetDateTime.parse("2026-09-09T12:00:00.123456+09:00")
        val request = OffsetDateTime.parse("2026-09-09T02:59:59.999999999Z")
        assertThat(CompanyMergeWriteTime.resolve(request, null, stored).toInstant()).isEqualTo(stored.toInstant())
    }

    @Test
    fun `submicrosecond request is explicitly floored rather than rounded into the deadline`() {
        val deadline = OffsetDateTime.parse("2026-09-09T03:00:01Z")
        val before = deadline.minusNanos(1)
        assertThat(CompanyMergeWriteTime.resolve(before)).isEqualTo(deadline.minusNanos(1000))
        assertThat(CompanyMergeWriteTime.resolve(deadline)).isEqualTo(deadline)
        assertThat(CompanyMergeWriteTime.resolve(deadline.plusNanos(999))).isEqualTo(deadline)
    }

    @Test
    fun `later application write stays monotonic after clock moves backward`() {
        val origin = OffsetDateTime.parse("2026-09-09T03:00:00.123456Z")
        val first = CompanyMergeWriteTime.resolve(origin.plusSeconds(3).plusNanos(999), origin)
        val next = CompanyMergeWriteTime.resolve(origin.minusSeconds(1), origin, first)
        assertThat(next).isEqualTo(first)
        assertThat(next.nano).isEqualTo(123456000)
    }
}

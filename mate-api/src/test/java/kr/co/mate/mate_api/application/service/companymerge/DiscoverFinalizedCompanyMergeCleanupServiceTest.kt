package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupDiscoveryPort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class DiscoverFinalizedCompanyMergeCleanupServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-09-13T16:20:30.123456789Z"), ZoneOffset.ofHours(9))
    private val expected = OffsetDateTime.parse("2026-09-14T01:20:30.123456789+09:00")

    @Test
    fun `탐색 상한과 고정 Clock 시각을 한 번 전달하고 등록 건수를 그대로 반환한다`() {
        for (result in listOf(0, 3)) {
            val received = mutableListOf<Pair<Int, OffsetDateTime>>()
            val discovery =
                object : FinalizedCompanyMergeCleanupDiscoveryPort {
                    override fun discoverBatch(
                        limit: Int,
                        now: OffsetDateTime,
                    ): Int {
                        received.add(limit to now)
                        return result
                    }
                }
            val service = DiscoverFinalizedCompanyMergeCleanupService(discovery, clock)

            assertThat(service.discoverBatch(7)).isEqualTo(result)
            assertThat(received).containsExactly(7 to expected)
        }
    }

    @Test
    fun `탐색 저장 실패를 빈 결과로 숨기거나 재시도하지 않고 그대로 전달한다`() {
        val received = mutableListOf<Pair<Int, OffsetDateTime>>()
        val failure = IllegalStateException("synthetic discovery persistence failure")
        val discovery =
            object : FinalizedCompanyMergeCleanupDiscoveryPort {
                override fun discoverBatch(
                    limit: Int,
                    now: OffsetDateTime,
                ): Int {
                    received.add(limit to now)
                    throw failure
                }
            }
        val service = DiscoverFinalizedCompanyMergeCleanupService(discovery, clock)

        assertThat(assertThrows<IllegalStateException> { service.discoverBatch(11) }).isSameAs(failure)
        assertThat(received).containsExactly(11 to expected)
    }
}

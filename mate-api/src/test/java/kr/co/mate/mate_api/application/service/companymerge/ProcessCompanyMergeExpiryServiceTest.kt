package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class ProcessCompanyMergeExpiryServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-09-13T16:20:30.123456789Z"), ZoneOffset.ofHours(9))
    private val expected = OffsetDateTime.parse("2026-09-14T01:20:30.123456789+09:00")

    @Test
    fun `고정 Clock 시각을 정확히 한 번 전달하고 처리 여부를 그대로 반환한다`() {
        for (result in listOf(true, false)) {
            val received = mutableListOf<OffsetDateTime>()
            val persistence =
                CompanyMergeExpiryPersistencePort { now ->
                    received.add(now)
                    result
                }
            val service = ProcessCompanyMergeExpiryService(persistence, clock)

            assertThat(service.processNext()).isEqualTo(result)
            assertThat(received).containsExactly(expected)
        }
    }

    @Test
    fun `저장 경계 예외를 미처리 결과로 숨기거나 재시도하지 않고 그대로 전달한다`() {
        val received = mutableListOf<OffsetDateTime>()
        val failure = IllegalStateException("synthetic expiry persistence failure")
        val persistence =
            CompanyMergeExpiryPersistencePort { now ->
                received.add(now)
                throw failure
            }
        val service = ProcessCompanyMergeExpiryService(persistence, clock)

        assertThat(assertThrows<IllegalStateException> { service.processNext() }).isSameAs(failure)
        assertThat(received).containsExactly(expected)
    }
}

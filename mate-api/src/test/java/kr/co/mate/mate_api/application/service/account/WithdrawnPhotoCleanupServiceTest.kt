package kr.co.mate.mate_api.application.service.account

import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanup
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanupPort
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoStoragePort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.OffsetDateTime

class WithdrawnPhotoCleanupServiceTest {
    private val now = OffsetDateTime.parse("2026-12-14T01:00:00Z")
    private var pending: WithdrawnPhotoCleanup? = WithdrawnPhotoCleanup(9, now, now)
    private val calls = mutableListOf<Long>()
    private val requests =
        object : WithdrawnPhotoCleanupPort {
            override fun firstPending() = pending

            override fun reschedule(
                task: WithdrawnPhotoCleanup,
                next: OffsetDateTime?,
            ) {
                pending = next?.let { WithdrawnPhotoCleanup(task.accountId, task.withdrawnAt, it) }
            }
        }

    private fun process(
        at: OffsetDateTime,
        delete: () -> Boolean = { true },
    ): Long? {
        val photos =
            WithdrawnPhotoStoragePort { id ->
                calls.add(id)
                delete()
            }
        return WithdrawnPhotoCleanupService(requests, photos, Clock.fixed(at.toInstant(), at.offset)).processNext()
    }

    @Test
    fun `처음 삭제한 뒤 만료 직전 시작한 전송까지 재확인하고 작업을 끝낸다`() {
        process(now)
        assertThat(pending?.scheduledAt).isEqualTo(now.plusMinutes(20))
        process(now.plusMinutes(19))
        assertThat(calls).containsExactly(9L)
        process(now.plusMinutes(20))
        assertThat(calls).containsExactly(9L, 9L)
        assertThat(pending).isNull()
        assertThat(process(now.plusDays(1))).isNull()
        assertThat(calls).hasSize(2)
    }

    @Test
    fun `빈 대기열을 본 서버도 새 이벤트 없이 다른 서버의 실패한 예약을 이어받는다`() {
        val original = pending
        pending = null
        val nextCheck = process(now)
        pending = original
        process(now) { false }

        assertThat(nextCheck).isEqualTo(60L)
        process(now.plusSeconds(requireNotNull(nextCheck)))
        assertThat(calls).containsExactly(9L, 9L)
        assertThat(pending?.scheduledAt).isEqualTo(now.plusMinutes(20))
    }

    @Test
    fun `재검사 시각이 지나도 실패가 계속되면 삭제 예약을 성공할 때까지 남긴다`() {
        process(now) { false }
        assertThat(pending?.scheduledAt).isEqualTo(now.plusMinutes(1))
        process(now.plusMinutes(30)) { error("저장소 지연") }
        assertThat(pending?.scheduledAt).isEqualTo(now.plusMinutes(31))
        process(now.plusMinutes(31))
        assertThat(pending).isNull()
        assertThat(calls).containsExactly(9L, 9L, 9L)
    }
}

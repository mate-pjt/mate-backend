package kr.co.mate.mate_api.adapter.input.scheduler.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.DiscoverFinalizedCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ProcessFinalizedCompanyMergeCleanupUseCase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class FinalizedCompanyMergeCleanupSchedulerTest {
    @Test
    fun `실패한 탐색과 개별 claim 뒤에도 상한까지만 실행한다`() {
        var scanned = 0
        var calls = 0
        val discovery =
            object : DiscoverFinalizedCompanyMergeCleanupUseCase {
                override fun discoverBatch(limit: Int): Int {
                    scanned = limit
                    error("failed discovery")
                }
            }
        val processing =
            object : ProcessFinalizedCompanyMergeCleanupUseCase {
                override fun processNext(): Boolean {
                    calls++
                    if (calls == 1) error("failed claim")
                    return true
                }
            }
        FinalizedCompanyMergeCleanupScheduler(discovery, processing, 3).process()
        assertThat(scanned).isEqualTo(3)
        assertThat(calls).isEqualTo(3)
        listOf(-1, 0, 1001).forEach { size ->
            assertThatThrownBy {
                FinalizedCompanyMergeCleanupScheduler(
                    discovery,
                    processing,
                    size,
                )
            }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `처리할 후보가 없으면 즉시 종료한다`() {
        var calls = 0
        val discovery =
            object : DiscoverFinalizedCompanyMergeCleanupUseCase {
                override fun discoverBatch(limit: Int) = 0
            }
        val processing =
            object : ProcessFinalizedCompanyMergeCleanupUseCase {
                override fun processNext(): Boolean {
                    calls++
                    return false
                }
            }
        FinalizedCompanyMergeCleanupScheduler(discovery, processing, 3).process()
        assertThat(calls).isEqualTo(1)
    }
}

package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraStaleCollectionRunRecoveryUseCase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class NaraStaleCollectionRunRecoverySchedulerTest {
    @Test
    @DisplayName("scheduler는 한 주기에 오래 끝나지 않은 수집 실행 정리를 한 번 실행한다")
    fun recover_delegatesOnce() {
        var calls = 0
        val scheduler =
            NaraStaleCollectionRunRecoveryScheduler {
                calls++
                2
            }

        scheduler.recover()
        scheduler.recover()

        assertThat(calls).isEqualTo(2)
    }

    @Test
    @DisplayName("정리 중 예외는 scheduler 밖으로 전파되지 않아 다음 주기 실행을 보존한다")
    fun recover_swallowsCycleFailure() {
        val scheduler =
            NaraStaleCollectionRunRecoveryScheduler(
                NaraStaleCollectionRunRecoveryUseCase { throw IllegalStateException("database unavailable") },
            )

        assertThatCode { scheduler.recover() }.doesNotThrowAnyException()
    }
}

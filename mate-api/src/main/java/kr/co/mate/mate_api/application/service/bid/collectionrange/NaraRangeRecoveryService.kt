package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRecoveryResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRecoveryUseCase
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** 매 tick 만료 정리를 먼저 처리하고 외부 호출 수와 경과 시간을 제한한다. 개별 HTTP는 최대 15초다. */
@Service
class NaraRangeRecoveryService(
    private val transactions: NaraRangeRecoveryTransactions,
    private val dispatch: NaraRangeDispatchCoordinator,
    private val properties: NaraRangeCollectionProperties,
) : NaraRangeRecoveryUseCase {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun recover(): NaraRangeRecoveryResult {
        if (!properties.enabled || !properties.dispatchEnabled) return NaraRangeRecoveryResult(0, 0, 0)
        // 운영 마감은 Clock을 쓰고, 한 tick의 자원 점유 예산만 단조 경과 시간으로 측정한다.
        val started = System.nanoTime()
        var inspected = 0
        var closed = 0
        var calls = 0
        var dispatchAttempts = 0
        for (id in transactions.candidates(true)) {
            if (System.nanoTime() - started >= 30_000_000_000L) break
            inspected++
            safely(id) { if (transactions.advance(id, true)) closed++ }
        }
        for (id in transactions.candidates(false)) {
            // 다음 HTTP가 최대 15초 걸려도 약 30초 예산에 들어갈 때만 시작한다. DB 잠금 대기는 별도이다.
            if (dispatchAttempts >= 10 || System.nanoTime() - started >= 15_000_000_000L) break
            inspected++
            safely(id) {
                if (transactions.advance(id, false)) {
                    closed++
                } else if (System.nanoTime() - started < 15_000_000_000L) {
                    // HTTP 뒤 저장 예외가 나도 이 tick의 호출 예산을 되돌리지 않는다.
                    dispatchAttempts++
                    if (dispatch.dispatch(id)) calls++
                }
            }
        }
        return NaraRangeRecoveryResult(inspected, closed, calls)
    }

    /** 운영 오류는 source 실패/성공 횟수로 바꾸지 않는다. 다음 tick의 영속 상태로 다시 조정한다. */
    private fun safely(
        targetId: Long,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (exception: RuntimeException) {
            AppLog.error(log, "RANGE_RECOVERY_TARGET_ERROR", "범위 대상 복구를 확정하지 못했습니다. targetId=$targetId", exception)
        }
    }
}

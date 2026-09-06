package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.DeliverMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailRetryPolicy
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 기존 transaction이 있는 호출을 거부하고, 짧은 저장 구간이 끝난 뒤에만 외부 접수를 요청한다. */
@Service
class MatchedBidEmailDeliveryService(
    private val transactions: MatchedBidEmailDeliveryTransactionService,
    private val mail: MatchedBidEmailMailPort,
    private val clock: Clock,
) : DeliverMatchedBidEmailUseCase {
    private val retryPolicy = MatchedBidEmailRetryPolicy()

    @Transactional(propagation = Propagation.NEVER)
    override fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult {
        var failed = 0
        val cleaned =
            try {
                if (limits.cleanupCount == 0) 0 else transactions.cleanup(limits)
            } catch (_: Exception) {
                failed++
                0
            }
        var started = 0
        var recorded = 0
        val handled = mutableSetOf<Long>()
        repeat(limits.deliveryCount) {
            if (!clock.instant().isBefore(limits.deadline)) return@repeat
            // 다른 작업자가 시작하지 않은 한 건을 확보한 뒤 계정과 현재 내용을 확인하여 시도를 확정한다.
            val claim =
                try {
                    transactions.claim(limits, handled)
                } catch (_: Exception) {
                    failed++
                    return@repeat
                } ?: return MatchedBidEmailDeliveryResult(started, recorded, failed, cleaned)
            handled.add(claim.jobId)
            val attempt =
                try {
                    transactions.begin(claim, limits)
                } catch (_: Exception) {
                    failed++
                    return@repeat
                } ?: return@repeat

            // commit한 시작 권한은 예산이 지났다고 취소하지 않는다. 이 외부 호출은 기록 재시도와 분리한다.
            started++
            val outcome =
                try {
                    mail.send(attempt.payload, limits.maxMimeBytes)
                } catch (_: Exception) {
                    MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.UNKNOWN)
                }
            if (record(attempt, outcome, limits)) recorded++ else failed++
        }
        return MatchedBidEmailDeliveryResult(started, recorded, failed, cleaned)
    }

    /** 같은 접수 결과만 최대 지정 횟수 저장한다. 기록 실패를 메일 재호출로 복구하지 않으며 원문 예외도 노출하지 않는다. */
    private fun record(
        attempt: MatchedBidEmailAttempt,
        outcome: MatchedBidEmailMailResult,
        limits: MatchedBidEmailDeliveryLimits,
    ): Boolean {
        val observedAt = clock.instant()
        val decision = retryPolicy.decide(outcome.outcome, attempt.attemptNo, observedAt, attempt.window)
        repeat(limits.completionAttempts) {
            try {
                return transactions.finish(attempt, outcome, decision, observedAt, limits.database)
            } catch (_: Exception) {
                // 이미 시작한 시도의 완료 기록만 독립된 짧은 저장 구간에서 다시 시도한다.
            }
        }
        return false
    }
}

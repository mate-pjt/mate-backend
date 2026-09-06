package kr.co.mate.mate_api.application.service.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRunResult
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidate
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRecipient
import kr.co.mate.mate_api.global.config.properties.BidDeadlineReminderProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 전체 실행은 트랜잭션을 갖지 않는다. 후보별 첫 묶음 이후 남은 페이지를 순환해 큰 공고의 독점을 줄인다. */
@Service
class ProcessBidDeadlineRemindersService(
    private val queries: BidDeadlineReminderCandidateQueryService,
    private val delivery: BidDeadlineReminderDeliveryService,
    private val properties: BidDeadlineReminderProperties,
) : ProcessBidDeadlineRemindersUseCase {
    private val log = LoggerFactory.getLogger(ProcessBidDeadlineRemindersService::class.java)

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    override fun processDue(): BidDeadlineReminderRunResult {
        val started = System.nanoTime()
        val state = RunState()
        val pending = ArrayDeque<Work>()
        var after: BidDeadlineReminderCandidate? = null
        var discover = true
        while (remaining(started) > 0) {
            // 새 후보를 먼저 한 페이지씩 처리하고, 발견이 끝나면 최대 50개 후보를 순환한다.
            val work =
                if (discover) {
                    if (state.checked >= properties.candidateLimit) {
                        discover = false
                        continue
                    }
                    val candidate =
                        try {
                            queries.next(after, remaining(started).takeIf { it > 0 } ?: break)
                        } catch (exception: RuntimeException) {
                            recordFailure(state, exception)
                            break
                        }
                    if (candidate == null) {
                        discover = false
                        continue
                    }
                    after = candidate
                    state.checked++
                    Work(candidate, null)
                } else {
                    pending.removeFirstOrNull() ?: break
                }
            try {
                val page = queries.recipients(work.candidate, work.after, remaining(started).takeIf { it > 0 } ?: break)
                if (page.isEmpty()) continue
                val result = delivery.deliver(work.candidate, page, remaining(started).takeIf { it > 0 } ?: break)
                // DeliveryService는 커밋 후에만 반환한다. 실패 트랜잭션의 INSERT 수는 합산하지 않는다.
                state.inserted += result.inserted
                state.excluded += result.excluded
                if (result.continueCandidate && page.size == properties.recipientBatchSize) {
                    pending.addLast(Work(work.candidate, page.last()))
                }
            } catch (exception: RuntimeException) {
                // 실패 트랜잭션은 이미 종료됐다. 이 후보는 이번 실행에서 제외하고 다음 후보를 계속한다.
                recordFailure(state, exception)
            }
        }
        return BidDeadlineReminderRunResult(state.checked, state.inserted, state.excluded, state.failed)
    }

    /** 업무 Clock 보정과 무관하게 새 조회·묶음 시작 여부를 결정한다. 0 이하면 더 시작하지 않는다. */
    private fun remaining(started: Long): Long = properties.runBudgetMillis - (System.nanoTime() - started) / 1_000_000

    /** 예외 메시지에는 SQL·알림 문구가 있을 수 있어 종류만 기록한다. 오류 묶음은 한 번만 센다. */
    private fun recordFailure(
        state: RunState,
        exception: RuntimeException,
    ) {
        state.failed++
        AppLog.warn(log, "bid_deadline_reminder_batch_failed", "exceptionType=${exception.javaClass.simpleName}")
    }

    private data class Work(
        val candidate: BidDeadlineReminderCandidate,
        val after: BidDeadlineReminderRecipient?,
    )

    private class RunState(
        var checked: Int = 0,
        var inserted: Int = 0,
        var excluded: Int = 0,
        var failed: Int = 0,
    )
}

package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.DeliverMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.PrepareMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** 느린 신규 준비가 이미 준비된 메일 기회를 빼앗지 않도록 전달을 먼저 실행한다. 단계별 새 예산을 만들지 않는다. */
@Service
class MatchedBidEmailProcessService(
    private val delivery: DeliverMatchedBidEmailUseCase,
    private val preparation: PrepareMatchedBidEmailUseCase,
    private val clock: Clock,
) : ProcessMatchedBidEmailUseCase {
    @Transactional(propagation = Propagation.NEVER)
    override fun process(command: ProcessMatchedBidEmailCommand): MatchedBidEmailProcessResult {
        val limits = command.limits
        val deadline = clock.instant().plus(limits.executionBudget)
        val database = MatchedBidEmailDatabaseLimits(limits.statementTimeout, limits.lockTimeout)
        var stageFailed = 0
        // 기존 준비 완료 메일을 먼저 처리하고, 실제 시작·정리 수만 전체 한도에서 차감한다.
        val first =
            try {
                delivery.deliver(deliveryLimits(command, deadline, database, limits.deliveryCount, limits.cleanupCount))
            } catch (_: Exception) {
                // 호출 전체가 실패하면 이미 사용한 수를 확정할 수 없어 같은 실행의 추가 전달은 하지 않는다.
                stageFailed++
                null
            }
        var prepared = MatchedBidEmailPreparationResult(null, 0, 0, 0)
        if (clock.instant().isBefore(deadline)) {
            try {
                prepared =
                    preparation.prepare(
                        MatchedBidEmailPreparationLimits(
                            limits.accountCount,
                            limits.preparationCount,
                            limits.candidateChunkSize,
                            deadline,
                            database,
                        ),
                    )
            } catch (_: Exception) {
                // 회차·열거 실패도 기존 READY를 무효화하지 않는다. 남은 전달 기회는 유지한다.
                stageFailed++
            }
        }
        var second = MatchedBidEmailDeliveryResult(0, 0, 0, 0)
        val remaining = limits.deliveryCount - (first?.started ?: limits.deliveryCount)
        if (remaining > 0 && first != null && clock.instant().isBefore(deadline)) {
            try {
                second = delivery.deliver(deliveryLimits(command, deadline, database, remaining, limits.cleanupCount - first.cleaned))
            } catch (_: Exception) {
                stageFailed++
            }
        }
        return MatchedBidEmailProcessResult(
            prepared.prepared,
            prepared.failed,
            prepared.failureRecordingFailed,
            (first?.started ?: 0) + second.started,
            (first?.recorded ?: 0) + second.recorded,
            (first?.failed ?: 0) + second.failed,
            (first?.cleaned ?: 0) + second.cleaned,
            stageFailed,
            !clock.instant().isBefore(deadline),
        )
    }

    /** 원점·주소는 재해석하지 않고 같은 절대 종료시각과 잔여 작업·정리 수를 전달 입력에 넣는다. 정리0은 DB 정리 생략이다. */
    private fun deliveryLimits(
        command: ProcessMatchedBidEmailCommand,
        deadline: Instant,
        database: MatchedBidEmailDatabaseLimits,
        count: Int,
        cleanup: Int,
    ): MatchedBidEmailDeliveryLimits =
        MatchedBidEmailDeliveryLimits(
            count,
            cleanup,
            deadline,
            database,
            command.limits.lease,
            command.limits.staleSending,
            command.origin,
            command.from,
            command.limits.maxMimeBytes,
            command.limits.completionAttempts,
        )
}

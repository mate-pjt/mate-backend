package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryAcceptanceResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.RetryAdminNotificationCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRetryReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRetryRequestPort
import kr.co.mate.mate_api.application.port.out.adminnotification.ReopenAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 발송 잠금 뒤 실패 대상 재개와 불변 재요청 결과 저장을 연결한다. */
@Service
@Transactional(timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}", isolation = Isolation.READ_COMMITTED)
class AdminNotificationRetryService(
    private val transactions: AdminNotificationTransactions,
    private val dispatches: AdminNotificationDispatchPort,
    private val retries: AdminNotificationRetryRequestPort,
    private val clock: Clock,
) : AdminNotificationRetryUseCase {
    override fun retry(command: RetryAdminNotificationCommand): AdminNotificationRetryAcceptanceResult {
        val budget = transactions.budget()
        val hash = AdminNotificationRequestFingerprint.retry(command)
        // 기존 접수 결과는 이후 revision이나 terminal 상태보다 먼저 확인한다.
        retries.find(command.dispatchId, command.requestKey, budget)?.let { return existing(it, hash) }
        val current =
            dispatches.find(command.dispatchId, true, budget)
                ?: throw MateException(AdminNotificationErrorCode.DISPATCH_NOT_FOUND)
        // 잠금 대기 중 다른 거래가 같은 재처리를 접수했을 수 있어 다시 읽는다.
        retries.find(command.dispatchId, command.requestKey, budget)?.let { return existing(it, hash) }
        val summary = current.summary
        if (summary.revision != command.expectedRevision) throw MateException(AdminNotificationErrorCode.REVISION_CONFLICT)
        if (summary.status !in setOf(AdminNotificationDispatchStatus.FAILED, AdminNotificationDispatchStatus.PARTIALLY_FAILED) ||
            summary.failedCount <= 0
        ) {
            throw MateException(AdminNotificationErrorCode.RETRY_NOT_ALLOWED)
        }

        // DB가 FAILED 실제 전이 수를 집계한다. 개별 명단을 메모리에 올리지 않고 같은 거래로 결과를 보존한다.
        val accepted =
            retries.reopen(
                ReopenAdminNotificationRecipientsCommand(
                    command.dispatchId,
                    command.requestKey,
                    hash,
                    command.expectedRevision,
                    summary.failedCount,
                    command.actor,
                    OffsetDateTime.now(clock),
                ),
                budget,
            )
        return AdminNotificationRetryAcceptanceResult(accepted.result(), true)
    }

    /** 저장된 재처리 결과만 반환해 이후 발송 회차의 변화가 과거 접수 결과를 바꾸지 않게 한다. */
    private fun existing(
        row: AdminNotificationRetryReadModel,
        hash: String,
    ): AdminNotificationRetryAcceptanceResult {
        if (row.requestHash != hash) throw MateException(AdminNotificationErrorCode.REQUEST_KEY_CONFLICT)
        return AdminNotificationRetryAcceptanceResult(row.result(), false)
    }
}

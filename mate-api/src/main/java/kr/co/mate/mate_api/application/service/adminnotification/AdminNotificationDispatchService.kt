package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchAcceptanceResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientSnapshotPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplatePort
import kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.FinishAdminNotificationDispatchCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.ReserveAdminNotificationDispatchCommand
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 요청 키 확보, 출처 확인, 명단 확정을 한 거래로 연결한다. HTTP 응답은 거래 프록시의 commit 뒤 만들어진다. */
@Service
@Transactional(timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}", isolation = Isolation.READ_COMMITTED)
class AdminNotificationDispatchService(
    private val transactions: AdminNotificationTransactions,
    private val dispatches: AdminNotificationDispatchPort,
    private val templates: AdminNotificationTemplatePort,
    private val recipients: AdminNotificationRecipientSnapshotPort,
    private val clock: Clock,
) : AdminNotificationDispatchUseCase {
    override fun confirm(command: ConfirmAdminNotificationCommand): AdminNotificationDispatchAcceptanceResult {
        val budget = transactions.budget()
        val hash = AdminNotificationRequestFingerprint.confirm(command)
        // 원래 키가 있으면 현재 자격을 읽기 전에 저장된 입력과 결과를 확인한다.
        dispatches.findByKey(command.requestKey, budget)?.let { return existing(it, hash) }
        val now = OffsetDateTime.now(clock)
        val id =
            dispatches.reserve(
                ReserveAdminNotificationDispatchCommand(command.requestKey, hash, command.target, command.content, command.actor, now),
                budget,
            )
        if (id == null) {
            // 즉시 unique 경쟁이 끝난 뒤 새 READ_COMMITTED 조회로 승자의 확정 행을 읽는다.
            val winner = checkNotNull(dispatches.findByKey(command.requestKey, budget)) { "확정된 요청 키를 다시 읽을 수 없습니다." }
            return existing(winner, hash)
        }

        // 키를 확보한 거래만 현재 출처를 잠그고 검증한다. 최종 문구는 요청값을 유지한다.
        val source =
            command.templateReference?.let { reference ->
                val row =
                    templates.find(reference.templateId, true, budget)
                        ?: throw MateException(AdminNotificationErrorCode.TEMPLATE_NOT_FOUND)
                if (row.revision != reference.expectedRevision) throw MateException(AdminNotificationErrorCode.REVISION_CONFLICT)
                if (row.disabledAt != null) throw MateException(AdminNotificationErrorCode.TEMPLATE_DISABLED)
                row
            }

        // 한 DB 문장에서 전체 명단과 요약을 저장한다. 실패/0명은 임시 요청 행까지 rollback한다.
        val snapshot = recipients.copy(CopyAdminNotificationRecipientsCommand(id, command.target, now), budget)
        if (!snapshot.targetExists) throw MateException(AdminNotificationErrorCode.TARGET_NOT_FOUND)
        if (snapshot.recipientCount == 0L) throw MateException(AdminNotificationErrorCode.EMPTY_RECIPIENTS)
        val finished =
            dispatches.finish(
                FinishAdminNotificationDispatchCommand(id, snapshot.recipientCount, requireNotNull(snapshot.summary), source),
                budget,
            )
        return AdminNotificationDispatchAcceptanceResult(finished.result(), true)
    }

    /** 같은 키의 다른 입력만 충돌로 거부한다. 현재 상태를 재검증하거나 저장 값을 덮어쓰지 않는다. */
    private fun existing(
        row: AdminNotificationDispatchReadModel,
        hash: String,
    ): AdminNotificationDispatchAcceptanceResult {
        if (row.requestHash != hash) throw MateException(AdminNotificationErrorCode.REQUEST_KEY_CONFLICT)
        return AdminNotificationDispatchAcceptanceResult(row.result(), false)
    }
}

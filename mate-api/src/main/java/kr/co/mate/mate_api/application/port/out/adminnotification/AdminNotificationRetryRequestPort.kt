package kr.co.mate.mate_api.application.port.out.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import java.time.OffsetDateTime
import java.util.UUID

/** dispatch 잠금 아래 실패 행 재개와 재처리 결과 보존을 담당한다. */
interface AdminNotificationRetryRequestPort {
    /**
     * 불변 재처리 결과를 조회한다.
     * @param dispatchId 재처리 발송 ID
     * @param requestKey 정규화 UUID
     * @param budget 거래 예산
     * @return 저장된 결과. 아직 없는 요청은 null
     */
    fun find(
        dispatchId: Long,
        requestKey: UUID,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationRetryReadModel?

    /**
     * 잠근 발송의 FAILED 행만 PENDING으로 바꾼다.
     * @param command 잠근 발송 ID/예상 실패수/기대 버전과 요청 hash/주체/시각
     * @param budget 같은 거래의 실행 예산
     * @return 실제 전이 수와 새 버전/회차를 보존한 재처리 결과
     * @throws IllegalStateException 실제 전이 수/버전 갱신이 잠근 발송과 다르면 rollback하며 중복 성공으로 처리하지 않는다.
     */
    fun reopen(
        command: ReopenAdminNotificationRecipientsCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationRetryReadModel
}

/** terminal 발송의 잠금 아래 만든 재개 입력이다. */
data class ReopenAdminNotificationRecipientsCommand(
    val dispatchId: Long,
    val requestKey: UUID,
    val requestHash: String,
    val expectedRevision: Long,
    val expectedFailedCount: Long,
    val actor: AdminNotificationActor,
    val now: OffsetDateTime,
)

/** 재처리 접수 순간의 불변 저장 결과다. hash는 내부 비교용이다. */
data class AdminNotificationRetryReadModel(
    val dispatchId: Long,
    val requestKey: UUID,
    val requestHash: String,
    val acceptedRecipientCount: Long,
    val acceptedRevision: Long,
    val recoveryRound: Long,
    val actor: AdminNotificationActor,
    val createdAt: OffsetDateTime,
)

package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRecipientStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 본문과 명단을 포함하지 않는 발송 목록 HTTP 표현이다. */
data class AdminNotificationDispatchSummaryResponse(
    val dispatchId: Long,
    val target: AdminNotificationTargetResponse,
    val targetSummary: String,
    val title: String,
    val sourceTemplateId: Long?,
    val sourceTemplateName: String?,
    val sourceTemplateRevision: Long?,
    val createdPrincipal: String,
    val createdOperatorId: Long?,
    val confirmedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
    val recipientCount: Long,
    val deliveredCount: Long,
    val failedCount: Long,
    val outstandingCount: Long,
    val status: AdminNotificationDispatchStatus,
    val revision: Long,
)

/** 상세 HTTP 표현은 당시 문구와 요청 키를 포함하고 내부 hash는 노출하지 않는다. */
data class AdminNotificationDispatchResponse(
    val dispatchId: Long,
    val target: AdminNotificationTargetResponse,
    val targetSummary: String,
    val title: String,
    val body: String,
    val actionPath: String?,
    val requestKey: UUID,
    val sourceTemplateId: Long?,
    val sourceTemplateName: String?,
    val sourceTemplateRevision: Long?,
    val createdPrincipal: String,
    val createdOperatorId: Long?,
    val confirmedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
    val recipientCount: Long,
    val deliveredCount: Long,
    val failedCount: Long,
    val outstandingCount: Long,
    val status: AdminNotificationDispatchStatus,
    val revision: Long,
)

/** 확정 명단의 안전한 처리 정보다. 이메일과 문구를 포함하지 않는다. */
data class AdminNotificationRecipientResponse(
    val accountId: Long,
    val status: AdminNotificationRecipientStatus,
    val attemptCount: Int,
    val totalAttemptCount: Long,
    val failureCode: String?,
)

/** 다음 cursor가 null이면 마지막 페이지다. */
data class AdminNotificationRecipientPageResponse(
    val content: List<AdminNotificationRecipientResponse>,
    val nextAfterAccountId: Long?,
)

/** 재처리를 접수한 시점의 값이다. accepted는 전달 완료 표시가 아니다. */
data class AdminNotificationRetryResponse(
    val dispatchId: Long,
    val requestKey: UUID,
    val acceptedRecipientCount: Long,
    val acceptedRevision: Long,
    val recoveryRound: Long,
    val createdPrincipal: String,
    val createdOperatorId: Long?,
    val acceptedAt: OffsetDateTime,
)

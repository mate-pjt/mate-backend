package kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit

import java.time.OffsetDateTime
import java.util.UUID

enum class AdminBidNoticeAuditAction {
    RECOLLECT_PURCHASE_ITEMS,
    RECOLLECT_BASE_AMOUNT,
    RECOLLECT_A_VALUE,
}

enum class AdminBidNoticeAuditTargetType {
    BID_NOTICE,
}

enum class AdminBidNoticeAuditResult {
    ACCEPTED,
    COMPLETED,
    FAILED,
}

data class AdminBidNoticeAuditEventPageResult(
    val items: List<AdminBidNoticeAuditEventItemResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements - 1) / size + 1).toInt()
    val hasNext: Boolean = page.toLong() + 1 < totalPages.toLong()
}

data class AdminBidNoticeAuditEventItemResult(
    val id: Long,
    val action: AdminBidNoticeAuditAction,
    val manualExecutionId: UUID,
    val targetType: AdminBidNoticeAuditTargetType,
    val targetId: Long,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
    val result: AdminBidNoticeAuditResult,
    val safeSummary: String,
    val errorCode: String?,
    val occurredAt: OffsetDateTime,
)

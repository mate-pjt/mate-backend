package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditTargetType
import java.time.OffsetDateTime
import java.util.UUID

data class AdminBidNoticeAuditEventPageResponse(
    val items: List<AdminBidNoticeAuditEventItemResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
)

data class AdminBidNoticeAuditEventItemResponse(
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

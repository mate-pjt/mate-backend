package kr.co.mate.mate_api.application.port.out.adminaudit

import java.time.OffsetDateTime
import java.util.UUID

data class AdminAuditEventReadModel(
    val id: Long,
    val action: AdminAuditAction,
    val commandId: UUID,
    val targetType: AdminAuditTargetType,
    val targetId: Long,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
    val result: AdminAuditResult,
    val safeSummary: String,
    val errorCode: String?,
    val occurredAt: OffsetDateTime,
)

data class AdminAuditEventAppendResult(
    val event: AdminAuditEventReadModel,
    val duplicate: Boolean,
)

data class AdminAuditEventPageReadModel(
    val items: List<AdminAuditEventReadModel>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

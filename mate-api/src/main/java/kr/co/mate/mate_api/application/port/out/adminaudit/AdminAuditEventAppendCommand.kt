package kr.co.mate.mate_api.application.port.out.adminaudit

import java.time.OffsetDateTime
import java.util.UUID

data class AdminAuditEventAppendCommand(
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
    val createdAt: OffsetDateTime,
)

data class AdminAuditCommandContext(
    val action: AdminAuditAction,
    val commandId: UUID,
    val targetType: AdminAuditTargetType,
    val targetId: Long,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
)

package kr.co.mate.mate_api.application.port.out.adminaudit

import java.util.UUID

interface AdminAuditEventAppendPort {
    fun findAcceptedForUpdate(
        action: AdminAuditAction,
        commandId: UUID,
    ): AdminAuditEventReadModel?

    fun append(command: AdminAuditEventAppendCommand): AdminAuditEventAppendResult
}

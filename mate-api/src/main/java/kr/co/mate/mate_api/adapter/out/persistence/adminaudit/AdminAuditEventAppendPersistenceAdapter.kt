package kr.co.mate.mate_api.adapter.out.persistence.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditAction
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendCommand
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendPort
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendResult
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventReadModel
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_AUDIT_EVENTS
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 감사 event INSERT와 unique 충돌 시 동일 event 조회만 담당한다. */
@Repository
internal class AdminAuditEventAppendPersistenceAdapter(
    private val dsl: DSLContext,
) : AdminAuditEventAppendPort {
    override fun findAcceptedForUpdate(
        action: AdminAuditAction,
        commandId: UUID,
    ): AdminAuditEventReadModel? =
        dsl
            .selectFrom(ADMIN_AUDIT_EVENTS)
            .where(commandCondition(action, commandId))
            .and(ADMIN_AUDIT_EVENTS.RESULT.eq(AdminAuditResult.ACCEPTED.name))
            .forUpdate()
            .fetchOne()
            ?.toAdminAuditEventReadModel()

    override fun append(command: AdminAuditEventAppendCommand): AdminAuditEventAppendResult {
        val inserted =
            dsl
                .insertInto(ADMIN_AUDIT_EVENTS)
                .set(ADMIN_AUDIT_EVENTS.ACTION, command.action.name)
                .set(ADMIN_AUDIT_EVENTS.COMMAND_ID, command.commandId)
                .set(ADMIN_AUDIT_EVENTS.TARGET_TYPE, command.targetType.name)
                .set(ADMIN_AUDIT_EVENTS.TARGET_ID, command.targetId)
                .set(ADMIN_AUDIT_EVENTS.ACTOR_PRINCIPAL, command.actorPrincipal)
                .set(ADMIN_AUDIT_EVENTS.ACTOR_OPERATOR_ID, command.actorOperatorId)
                .set(ADMIN_AUDIT_EVENTS.RESULT, command.result.name)
                .set(ADMIN_AUDIT_EVENTS.SAFE_SUMMARY, command.safeSummary)
                .set(ADMIN_AUDIT_EVENTS.ERROR_CODE, command.errorCode)
                .set(ADMIN_AUDIT_EVENTS.OCCURRED_AT, command.occurredAt)
                .set(ADMIN_AUDIT_EVENTS.CREATED_AT, command.createdAt)
                .onConflictDoNothing()
                .returning()
                .fetchOne()
                ?.toAdminAuditEventReadModel()
        if (inserted != null) return AdminAuditEventAppendResult(inserted, duplicate = false)

        val existing =
            dsl
                .selectFrom(ADMIN_AUDIT_EVENTS)
                .where(commandCondition(command.action, command.commandId))
                .and(resultPhaseCondition(command.result))
                .fetchOne()
                ?.toAdminAuditEventReadModel()
                ?: auditConsistencyError("unique 충돌한 감사 event를 조회할 수 없습니다.")
        return AdminAuditEventAppendResult(existing, duplicate = true)
    }

    private fun commandCondition(
        action: AdminAuditAction,
        commandId: UUID,
    ): Condition =
        ADMIN_AUDIT_EVENTS.ACTION
            .eq(action.name)
            .and(ADMIN_AUDIT_EVENTS.COMMAND_ID.eq(commandId))

    private fun resultPhaseCondition(result: AdminAuditResult): Condition =
        if (result == AdminAuditResult.ACCEPTED) {
            ADMIN_AUDIT_EVENTS.RESULT.eq(AdminAuditResult.ACCEPTED.name)
        } else {
            ADMIN_AUDIT_EVENTS.RESULT.`in`(AdminAuditResult.COMPLETED.name, AdminAuditResult.FAILED.name)
        }
}

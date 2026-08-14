package kr.co.mate.mate_api.adapter.out.persistence.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_AUDIT_EVENTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Record

internal fun Record.toAdminAuditEventReadModel(): AdminAuditEventReadModel =
    AdminAuditEventReadModel(
        id = requiredAuditValue(this[ADMIN_AUDIT_EVENTS.ID], "감사 event ID가 없습니다."),
        action = auditEnum(requiredAuditValue(this[ADMIN_AUDIT_EVENTS.ACTION], "감사 action이 없습니다.")),
        commandId = requiredAuditValue(this[ADMIN_AUDIT_EVENTS.COMMAND_ID], "감사 command ID가 없습니다."),
        targetType = auditEnum(requiredAuditValue(this[ADMIN_AUDIT_EVENTS.TARGET_TYPE], "감사 target type이 없습니다.")),
        targetId = requiredAuditValue(this[ADMIN_AUDIT_EVENTS.TARGET_ID], "감사 target ID가 없습니다."),
        actorPrincipal = requiredAuditValue(this[ADMIN_AUDIT_EVENTS.ACTOR_PRINCIPAL], "감사 actor principal이 없습니다."),
        actorOperatorId = this[ADMIN_AUDIT_EVENTS.ACTOR_OPERATOR_ID],
        result = auditEnum(requiredAuditValue(this[ADMIN_AUDIT_EVENTS.RESULT], "감사 결과가 없습니다.")),
        safeSummary = requiredAuditValue(this[ADMIN_AUDIT_EVENTS.SAFE_SUMMARY], "감사 안전 요약이 없습니다."),
        errorCode = this[ADMIN_AUDIT_EVENTS.ERROR_CODE],
        occurredAt = requiredAuditValue(this[ADMIN_AUDIT_EVENTS.OCCURRED_AT], "감사 발생시각이 없습니다."),
    )

internal fun <T : Any> requiredAuditValue(
    value: T?,
    message: String,
): T = value ?: auditConsistencyError(message)

internal inline fun <reified T : Enum<T>> auditEnum(value: String): T =
    enumValues<T>().firstOrNull { it.name == value }
        ?: auditConsistencyError("감사 enum 값을 해석할 수 없습니다. type=${T::class.simpleName}, value=$value")

internal fun auditConsistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

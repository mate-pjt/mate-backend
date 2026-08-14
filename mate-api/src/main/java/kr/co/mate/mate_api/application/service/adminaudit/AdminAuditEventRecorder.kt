package kr.co.mate.mate_api.application.service.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditCommandContext
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendCommand
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendPort
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventReadModel
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 기존 command/status transaction 안에서만 감사 event를 append한다. */
@Service
class AdminAuditEventRecorder(
    private val appendPort: AdminAuditEventAppendPort,
    private val safePolicy: AdminAuditEventSafePolicy,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun recordAccepted(
        context: AdminAuditCommandContext,
        occurredAt: OffsetDateTime,
    ): AdminAuditEventReadModel = append(context, AdminAuditResult.ACCEPTED, null, occurredAt, validateAccepted = false)

    @Transactional(propagation = Propagation.MANDATORY)
    fun recordTerminal(
        context: AdminAuditCommandContext,
        result: AdminAuditResult,
        failureReason: AdminAuditFailureReason?,
        occurredAt: OffsetDateTime,
    ): AdminAuditEventReadModel {
        if (result == AdminAuditResult.ACCEPTED) consistencyError("terminal 감사 결과에 ACCEPTED를 사용할 수 없습니다.")
        return append(context, result, failureReason, occurredAt, validateAccepted = true)
    }

    private fun append(
        context: AdminAuditCommandContext,
        result: AdminAuditResult,
        failureReason: AdminAuditFailureReason?,
        occurredAt: OffsetDateTime,
        validateAccepted: Boolean,
    ): AdminAuditEventReadModel {
        validateContext(context)
        if (validateAccepted) {
            val accepted =
                appendPort.findAcceptedForUpdate(context.action, context.commandId)
                    ?: consistencyError("terminal 감사 event에 대응하는 ACCEPTED가 없습니다.")
            validateIdentity(accepted, context)
            if (accepted.result != AdminAuditResult.ACCEPTED) consistencyError("ACCEPTED 감사 event 결과가 올바르지 않습니다.")
        }
        val safe = safePolicy.project(context.action, result, failureReason)
        val appended =
            appendPort.append(
                AdminAuditEventAppendCommand(
                    action = context.action,
                    commandId = context.commandId,
                    targetType = context.targetType,
                    targetId = context.targetId,
                    actorPrincipal = context.actorPrincipal,
                    actorOperatorId = context.actorOperatorId,
                    result = result,
                    safeSummary = safe.safeSummary,
                    errorCode = safe.errorCode,
                    occurredAt = occurredAt,
                    createdAt = occurredAt,
                ),
            )
        validateIdentity(appended.event, context)
        if (appended.event.result != result) {
            consistencyError("같은 감사 command에 반대 terminal 결과가 이미 존재합니다.")
        }
        return appended.event
    }

    private fun validateContext(context: AdminAuditCommandContext) {
        if (context.targetId <= 0 || context.actorPrincipal.isBlank() || context.actorPrincipal.length > 100) {
            consistencyError("감사 command identity가 올바르지 않습니다.")
        }
        if (context.actorOperatorId != null && context.actorOperatorId <= 0) {
            consistencyError("감사 operator ID가 올바르지 않습니다.")
        }
    }

    private fun validateIdentity(
        event: AdminAuditEventReadModel,
        context: AdminAuditCommandContext,
    ) {
        if (event.action != context.action ||
            event.commandId != context.commandId ||
            event.targetType != context.targetType ||
            event.targetId != context.targetId ||
            event.actorPrincipal != context.actorPrincipal ||
            event.actorOperatorId != context.actorOperatorId
        ) {
            consistencyError("감사 event와 command identity가 일치하지 않습니다.")
        }
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

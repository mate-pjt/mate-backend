package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchSummaryResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryResult

internal fun AdminNotificationDispatchSummaryResult.response() =
    AdminNotificationDispatchSummaryResponse(
        dispatchId,
        AdminNotificationTargetResponse(target.type, target.companyId, target.accountId),
        targetSummary,
        title,
        sourceTemplateId,
        sourceTemplateName,
        sourceTemplateRevision,
        actor.principal,
        actor.operatorId,
        confirmedAt,
        completedAt,
        recipientCount,
        deliveredCount,
        failedCount,
        outstandingCount,
        status,
        revision,
    )

internal fun AdminNotificationDispatchResult.response(): AdminNotificationDispatchResponse =
    with(summary) {
        AdminNotificationDispatchResponse(
            dispatchId,
            AdminNotificationTargetResponse(target.type, target.companyId, target.accountId),
            targetSummary,
            title,
            body,
            actionPath,
            requestKey,
            sourceTemplateId,
            sourceTemplateName,
            sourceTemplateRevision,
            actor.principal,
            actor.operatorId,
            confirmedAt,
            completedAt,
            recipientCount,
            deliveredCount,
            failedCount,
            outstandingCount,
            status,
            revision,
        )
    }

internal fun AdminNotificationRetryResult.response() =
    AdminNotificationRetryResponse(
        dispatchId,
        requestKey,
        acceptedRecipientCount,
        acceptedRevision,
        recoveryRound,
        actor.principal,
        actor.operatorId,
        acceptedAt,
    )

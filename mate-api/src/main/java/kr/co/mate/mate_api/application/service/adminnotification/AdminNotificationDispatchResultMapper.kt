package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchSummaryResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryResult
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchSummaryReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRetryReadModel

/** 저장된 집계에서 미완료 수를 뺄셈 순서로 구한다. 현재 명단/템플릿을 다시 조회하지 않는다. */
internal fun AdminNotificationDispatchSummaryReadModel.result() =
    AdminNotificationDispatchSummaryResult(
        id,
        target,
        targetSummary,
        title,
        sourceTemplateId,
        sourceTemplateName,
        sourceTemplateRevision,
        actor,
        confirmedAt,
        completedAt,
        recipientCount,
        deliveredCount,
        failedCount,
        recipientCount - deliveredCount - failedCount,
        status,
        revision,
    )

internal fun AdminNotificationDispatchReadModel.result() = AdminNotificationDispatchResult(summary.result(), body, actionPath, requestKey)

internal fun AdminNotificationRetryReadModel.result() =
    AdminNotificationRetryResult(
        dispatchId,
        requestKey,
        acceptedRecipientCount,
        acceptedRevision,
        recoveryRound,
        actor,
        createdAt,
    )

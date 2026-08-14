package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventPageResult

fun AdminBidNoticeAuditEventPageResult.toResponse(): AdminBidNoticeAuditEventPageResponse =
    AdminBidNoticeAuditEventPageResponse(
        items =
            items.map {
                AdminBidNoticeAuditEventItemResponse(
                    id = it.id,
                    action = it.action,
                    manualExecutionId = it.manualExecutionId,
                    targetType = it.targetType,
                    targetId = it.targetId,
                    actorPrincipal = it.actorPrincipal,
                    actorOperatorId = it.actorOperatorId,
                    result = it.result,
                    safeSummary = it.safeSummary,
                    errorCode = it.errorCode,
                    occurredAt = it.occurredAt,
                )
            },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

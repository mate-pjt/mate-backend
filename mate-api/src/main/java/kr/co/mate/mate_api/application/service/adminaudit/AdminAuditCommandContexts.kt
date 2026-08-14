package kr.co.mate.mate_api.application.service.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditAction
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditCommandContext
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditTargetType
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType

fun PurchaseItemManualCollectionRecord.toAdminAuditContext() =
    AdminAuditCommandContext(
        action = AdminAuditAction.RECOLLECT_PURCHASE_ITEMS,
        commandId = manualExecutionId,
        targetType = AdminAuditTargetType.BID_NOTICE,
        targetId = bidNoticeId,
        actorPrincipal = requestedByPrincipal,
        actorOperatorId = requestedByOperatorId,
    )

fun BidNoticeBaseAmountManualCollectionRecord.toAdminAuditContext() =
    AdminAuditCommandContext(
        action =
            when (targetType) {
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT -> AdminAuditAction.RECOLLECT_BASE_AMOUNT
                BidNoticeBaseAmountCollectionTargetType.A_VALUE -> AdminAuditAction.RECOLLECT_A_VALUE
            },
        commandId = manualExecutionId,
        targetType = AdminAuditTargetType.BID_NOTICE,
        targetId = bidNoticeId,
        actorPrincipal = requestedByPrincipal,
        actorOperatorId = requestedByOperatorId,
    )

package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventPageResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditTargetType
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventPageQuery
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventQueryPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class AdminBidNoticeAuditEventQueryService(
    private val queryPort: AdminAuditEventQueryPort,
) : AdminBidNoticeAuditEventQueryUseCase {
    override fun getAuditEvents(query: AdminBidNoticeAuditEventQuery): AdminBidNoticeAuditEventPageResult {
        validate(query)
        if (!queryPort.existsActiveBidNotice(query.bidNoticeId)) notFound(query.bidNoticeId)
        val page = queryPort.findPage(AdminAuditEventPageQuery(query.bidNoticeId, query.page, query.size))
        return AdminBidNoticeAuditEventPageResult(
            items =
                page.items.map {
                    AdminBidNoticeAuditEventItemResult(
                        id = it.id,
                        action = AdminBidNoticeAuditAction.valueOf(it.action.name),
                        manualExecutionId = it.commandId,
                        targetType = AdminBidNoticeAuditTargetType.valueOf(it.targetType.name),
                        targetId = it.targetId,
                        actorPrincipal = it.actorPrincipal,
                        actorOperatorId = it.actorOperatorId,
                        result = AdminBidNoticeAuditResult.valueOf(it.result.name),
                        safeSummary = it.safeSummary,
                        errorCode = it.errorCode,
                        occurredAt = it.occurredAt,
                    )
                },
            page = page.page,
            size = page.size,
            totalElements = page.totalElements,
        )
    }

    private fun validate(query: AdminBidNoticeAuditEventQuery) {
        validateId(query.bidNoticeId)
        if (query.page < 0 || query.size !in 1..AdminBidNoticeAuditEventQuery.MAX_SIZE) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "page 또는 size가 허용 범위를 벗어났습니다.")
        }
        if (query.page.toLong() * query.size.toLong() > Int.MAX_VALUE) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "page와 size 조합이 너무 큽니다.")
        }
    }
}

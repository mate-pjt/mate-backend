package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchPageResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchQueryUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRecipientPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRecipientPageResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRecipientResult
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchQueryPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientReadQuery
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 동일 읽기 거래에서 저장 이력과 확정 명단의 유한 페이지를 조합한다. */
@Service
@Transactional(readOnly = true, timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}", isolation = Isolation.REPEATABLE_READ)
class AdminNotificationDispatchQueryService(
    private val transactions: AdminNotificationTransactions,
    private val dispatches: AdminNotificationDispatchPort,
    private val queries: AdminNotificationDispatchQueryPort,
) : AdminNotificationDispatchQueryUseCase {
    override fun findPage(query: AdminNotificationDispatchPageQuery): AdminNotificationDispatchPageResult {
        val budget = transactions.budget()
        val page = query.pagination
        // 요약과 전체 건수는 같은 읽기 상태에서 구해 페이지 정보가 서로 다른 변경을 보지 않게 한다.
        val rows = queries.list(query.status, page.size, page.offset, budget)
        return AdminNotificationDispatchPageResult(rows.map { it.result() }, page.page, page.size, queries.count(query.status, budget))
    }

    override fun find(dispatchId: Long): AdminNotificationDispatchResult {
        if (dispatchId <= 0) throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
        return (
            dispatches.find(dispatchId, false, transactions.budget())
                ?: throw MateException(AdminNotificationErrorCode.DISPATCH_NOT_FOUND)
        ).result()
    }

    override fun recipients(query: AdminNotificationRecipientPageQuery): AdminNotificationRecipientPageResult {
        val budget = transactions.budget()
        // 발송 부재와 해당 조건에 맞는 수신자가 없는 경우를 구분한다.
        if (!queries.exists(query.dispatchId, budget)) throw MateException(AdminNotificationErrorCode.DISPATCH_NOT_FOUND)
        val rows =
            queries.recipients(
                AdminNotificationRecipientReadQuery(query.dispatchId, query.afterAccountId, query.status, query.size + 1),
                budget,
            )
        val page = rows.take(query.size)
        // 한 행 더 읽어 다음 페이지 존재만 확인한다. 커서는 응답에 포함된 마지막 계정이다.
        return AdminNotificationRecipientPageResult(
            page.map { AdminNotificationRecipientResult(it.accountId, it.status, it.attemptCount, it.totalAttemptCount, it.failureCode) },
            if (rows.size > query.size) page.last().accountId else null,
        )
    }
}

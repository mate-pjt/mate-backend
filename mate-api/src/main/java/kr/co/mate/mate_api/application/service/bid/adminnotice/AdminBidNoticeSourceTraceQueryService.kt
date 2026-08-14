package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTracePageResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQueryUseCase
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeSourceTraceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.query.AdminBidNoticeSourceTracePageQuery
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class AdminBidNoticeSourceTraceQueryService(
    private val factsPort: AdminBidNoticeFactsPort,
    private val tracePort: AdminBidNoticeSourceTraceQueryPort,
    private val errorPolicy: AdminBidNoticeSourceTraceErrorPolicy,
    private val requestKeyPolicy: AdminBidNoticeSafeRequestKeyPolicy,
) : AdminBidNoticeSourceTraceQueryUseCase {
    override fun getSourceTraces(query: AdminBidNoticeSourceTraceQuery): AdminBidNoticeSourceTracePageResult {
        validate(query)
        if (factsPort.findByBidNoticeId(query.bidNoticeId) == null) notFound(query.bidNoticeId)
        val page =
            tracePort.findPage(
                AdminBidNoticeSourceTracePageQuery(query.bidNoticeId, query.page, query.size),
            )
        if (page.totalElements < 0) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "source trace count가 음수입니다.")
        }
        val items =
            page.items.map { item ->
                val (errorCode, safeSummary) = errorPolicy.project(item.jobStatus)
                AdminBidNoticeSourceTraceItemResult(
                    operation = item.operation,
                    sourceEndpoint = item.sourceEndpoint,
                    requestKey = requestKeyPolicy.requireSafe(item.requestKey),
                    sourcePayloadId = item.sourcePayloadId,
                    processingJobId = item.processingJobId,
                    collectionRunId = item.collectionRunId,
                    jobStatus = item.jobStatus,
                    processingAttemptCount = item.processingAttemptCount,
                    itemCount = item.itemCount,
                    succeededItemCount = item.succeededItemCount,
                    failedItemCount = item.failedItemCount,
                    excludedItemCount = item.excludedItemCount,
                    errorCode = errorCode,
                    safeErrorSummary = safeSummary,
                    fetchedAt = item.fetchedAt,
                    updatedAt = item.updatedAt,
                )
            }
        return AdminBidNoticeSourceTracePageResult(items, page.page, page.size, page.totalElements)
    }

    private fun validate(query: AdminBidNoticeSourceTraceQuery) {
        validateId(query.bidNoticeId)
        if (query.page < 0 || query.size !in 1..AdminBidNoticeSourceTraceQuery.MAX_SIZE) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "page 또는 size가 허용 범위를 벗어났습니다.")
        }
        if (query.page.toLong() * query.size.toLong() > Int.MAX_VALUE) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "page와 size 조합이 너무 큽니다.")
        }
    }
}

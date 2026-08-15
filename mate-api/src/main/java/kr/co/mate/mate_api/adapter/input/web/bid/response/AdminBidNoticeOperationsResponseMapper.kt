package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTracePageResult

fun AdminBidNoticeQualityResult.toResponse(): AdminBidNoticeQualityResponse =
    AdminBidNoticeQualityResponse(
        bidNoticeId = bidNoticeId,
        status = status,
        issueCount = issueCount,
        issues = issues.map { AdminBidNoticeQualityIssueResponse(it.code, it.label, it.description, it.severity) },
        revision = revision,
    )

fun AdminBidNoticeSourceTracePageResult.toResponse(): AdminBidNoticeSourceTracePageResponse =
    AdminBidNoticeSourceTracePageResponse(
        items =
            items.map {
                AdminBidNoticeSourceTraceItemResponse(
                    operation = it.operation,
                    sourceEndpoint = it.sourceEndpoint,
                    requestKey = it.requestKey,
                    sourcePayloadId = it.sourcePayloadId,
                    processingJobId = it.processingJobId,
                    collectionRunId = it.collectionRunId,
                    jobStatus = it.jobStatus,
                    processingAttemptCount = it.processingAttemptCount,
                    itemCount = it.itemCount,
                    succeededItemCount = it.succeededItemCount,
                    failedItemCount = it.failedItemCount,
                    excludedItemCount = it.excludedItemCount,
                    errorCode = it.errorCode,
                    safeErrorSummary = it.safeErrorSummary,
                    fetchedAt = it.fetchedAt,
                    updatedAt = it.updatedAt,
                )
            },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

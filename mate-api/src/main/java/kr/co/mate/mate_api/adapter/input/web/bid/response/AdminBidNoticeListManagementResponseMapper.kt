package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListMetadataResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementResult

/** Application의 펼쳐진 행 page를 재계산 없이 관리자 목록 HTTP 계약으로 변환한다. */
fun AdminBidNoticeListResult.toResponse(): AdminBidNoticeListResponse =
    AdminBidNoticeListResponse(
        items =
            items.map {
                AdminBidNoticeListItemResponse(
                    notice = it.notice.toResponse(),
                    row =
                        AdminBidNoticeListRowResponse(
                            kind = it.row.kind,
                            bidClsfcNo = it.row.bidClsfcNo,
                            knownClassificationCount = it.row.knownClassificationCount,
                            observedAt = it.row.observedAt,
                            baseAmount = it.row.baseAmount,
                            baseAmountAvailability = it.row.baseAmountAvailability,
                        ),
                    management = it.admin.toResponse(),
                )
            },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

fun AdminBidNoticeManagementResult.toResponse(): AdminBidNoticeManagementResponse =
    AdminBidNoticeManagementResponse(
        bidNoticeId = bidNoticeId,
        licenseLimitStatus = licenseLimitStatus,
        dataQualityStatus = dataQualityStatus,
        qualityIssueCount = qualityIssueCount,
        qualityIssueCodes = qualityIssueCodes,
        latestCollectionRunId = latestCollectionRunId,
        lastCollectedAt = lastCollectedAt,
        lastEnrichedAt = lastEnrichedAt,
        updatedAt = updatedAt,
        revision = revision,
        exclusionStatus = exclusionStatus,
        availableActions = availableActions,
    )

private fun AdminBidNoticeListMetadataResult.toResponse(): AdminBidNoticeManagementSummaryResponse =
    AdminBidNoticeManagementSummaryResponse(
        scope = scope,
        knownClassificationCount = knownClassificationCount,
        providedValueCount = providedValueCount,
        minBaseAmount = minBaseAmount,
        maxBaseAmount = maxBaseAmount,
        singleBaseAmount = singleBaseAmount,
        lastCompleteSnapshotAt = lastCompleteSnapshotAt,
        classificationCatalogAvailability = classificationCatalogAvailability,
        licenseLimitStatus = licenseLimitStatus,
        displayState =
            AdminBidNoticeCompactDisplayStateResponse(
                licenseLimit = displayState.licenseLimit,
                participationRegion = displayState.participationRegion,
                baseAmount = displayState.baseAmount,
                aValue = displayState.aValue,
                purchaseItem = displayState.purchaseItem,
                purchaseItemStatus = displayState.purchaseItemStatus,
                bidResult = displayState.bidResult,
                bidResultCompleteness = displayState.bidResultCompleteness,
                projectAmountAvailability = displayState.projectAmountAvailability,
                pureConstructionCostAvailability = displayState.pureConstructionCostAvailability,
            ),
        dataQualityStatus = dataQualityStatus,
        qualityIssueCount = qualityIssueCount,
        qualityIssueCodes = qualityIssueCodes,
        latestCollectionRunId = latestCollectionRunId,
        lastCollectedAt = lastCollectedAt,
        lastEnrichedAt = lastEnrichedAt,
        updatedAt = updatedAt,
        revision = revision,
        exclusionStatus = exclusionStatus,
        availableActions = availableActions,
    )

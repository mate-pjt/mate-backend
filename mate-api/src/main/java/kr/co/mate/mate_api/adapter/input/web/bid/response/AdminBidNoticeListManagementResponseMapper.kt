package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListMetadataResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementResult

/** 서비스가 준비한 공고별 표시 행과 페이지 정보를 값 변경 없이 관리자 목록 응답으로 바꾼다. */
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

/** 관리자 상세 조회 결과의 사용자 공개 여부와 수집·품질 상태를 웹 응답으로 바꾼다. */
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
        userPublished = userPublished,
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
        userPublished = userPublished,
    )

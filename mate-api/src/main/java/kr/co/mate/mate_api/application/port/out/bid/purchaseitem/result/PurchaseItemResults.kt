package kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemApplyResult

data class PurchaseItemAppliedResult(
    val applyResult: BidNoticePurchaseItemApplyResult,
    val sectionStatus: BidNoticeEnrichmentStatus?,
    val externalErrorCode: String?,
    val externalErrorMessage: String?,
)

data class PurchaseItemExternalFailureResult(
    val targetId: Long,
    val duplicate: Boolean,
)

data class PurchaseItemReconciliationResult(
    val selectedCount: Int,
    val appliedCount: Int,
    val supersededCount: Int,
    val failedRetainedCount: Int,
)

/**
 * 구조적으로 처리 완료된 구매품목 페이지의 item 집계다.
 * 실패 item만 있어도 PARTIALLY_PROCESSED이며 FAILED는 페이지 자체를 신뢰할 수 없을 때만 사용한다.
 */
data class PurchaseItemFinalizeResult(
    val succeededCount: Int,
    val failedCount: Int,
    val excludedCount: Int,
)

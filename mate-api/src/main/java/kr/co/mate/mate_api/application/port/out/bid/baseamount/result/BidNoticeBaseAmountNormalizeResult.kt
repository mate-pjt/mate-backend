package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation

/** 기초금액 finalizer가 Job 상태와 처리 건수를 확정할 때 사용하는 정규화 결과다. */
data class BidNoticeBaseAmountNormalizeResult(
    val sourcePayloadId: Long,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val targetObservation: BidNoticeBaseAmountTargetObservation = BidNoticeBaseAmountTargetObservation.NOT_APPLICABLE,
)

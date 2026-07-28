package kr.co.mate.mate_api.application.service.bid.baseamount.parser

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentCandidate
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem

/** 기초금액 또는 A 전용 원문을 item 단위 결과로 분리한 값이다. */
data class NaraBidNoticeBaseAmountParseResult(
    val items: List<BidNoticeBaseAmountNormalizeItem>,
    val failures: List<BidNoticeBaseAmountNormalizeFailure>,
    val candidates: List<BidNoticeAValueComponentCandidate>,
    val excludedItemCount: Int,
    val batchFailure: NaraBidNoticeBaseAmountBatchFailure?,
) {
    val itemCount: Int = items.size + failures.size + excludedItemCount
}

data class NaraBidNoticeBaseAmountBatchFailure(
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
)

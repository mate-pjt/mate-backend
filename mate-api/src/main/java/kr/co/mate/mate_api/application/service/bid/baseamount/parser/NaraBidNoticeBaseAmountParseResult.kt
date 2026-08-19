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
    val envelope: NaraBidNoticeBaseAmountEnvelope?,
) {
    val itemCount: Int = items.size + failures.size + excludedItemCount
}

/** item 처리 전에 확정된 원문 envelope 단위 영구 실패다. */
data class NaraBidNoticeBaseAmountBatchFailure(
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
)

/** 원문 응답에 실제로 존재하는 pagination 필드와 정상 0건 코드를 보존한다. */
data class NaraBidNoticeBaseAmountEnvelope(
    val pageNo: Int?,
    val numOfRows: Int?,
    val totalCount: Int?,
    val paginationValid: Boolean,
    val explicitNoData: Boolean,
)

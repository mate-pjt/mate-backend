package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import java.time.OffsetDateTime

@Schema(description = "기초금액/A 단건 재확인 대상 조회 결과")
data class BidNoticeBaseAmountCollectionTargetResponse(
    val items: List<BidNoticeBaseAmountCollectionTargetItemResponse>,
    val returnedCount: Int,
)

@Schema(description = "기초금액/A 단건 재확인 대상")
data class BidNoticeBaseAmountCollectionTargetItemResponse(
    val requestKey: String,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val bidEndDate: OffsetDateTime,
    val nextCheckAt: OffsetDateTime,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
)

fun BidNoticeBaseAmountCollectionTargetResult.toResponse(): BidNoticeBaseAmountCollectionTargetResponse =
    BidNoticeBaseAmountCollectionTargetResponse(
        items = items.map { it.toResponse() },
        returnedCount = items.size,
    )

private fun BidNoticeBaseAmountCollectionTargetItem.toResponse(): BidNoticeBaseAmountCollectionTargetItemResponse =
    BidNoticeBaseAmountCollectionTargetItemResponse(
        requestKey = requestKey,
        bidNoticeId = bidNoticeId,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        bidEndDate = bidEndDate,
        nextCheckAt = nextCheckAt,
        targetType = targetType,
    )

package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetQuery

@Schema(description = "기초금액/A 단건 재확인 대상 조회 조건")
data class BidNoticeBaseAmountCollectionTargetRequest(
    @field:Min(1)
    @field:Max(1000L)
    @field:Schema(description = "반환 개수. 최대 1000", example = "100", defaultValue = "100")
    val limit: Int = BidNoticeBaseAmountCollectionTargetQuery.DEFAULT_LIMIT,
)

fun BidNoticeBaseAmountCollectionTargetRequest.toQuery(): BidNoticeBaseAmountCollectionTargetQuery =
    BidNoticeBaseAmountCollectionTargetQuery(limit)

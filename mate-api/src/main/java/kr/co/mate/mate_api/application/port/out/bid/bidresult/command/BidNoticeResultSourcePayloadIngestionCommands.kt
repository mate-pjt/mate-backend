package kr.co.mate.mate_api.application.port.out.bid.bidresult.command

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

data class BidNoticeResultSourcePayloadInsertCommand(
    val processingJobId: Long,
    val requestKey: String,
    val sourceOperation: BidNoticeResultSourceOperation,
    val requestScope: BidNoticeResultRequestScope,
    val businessType: BidType,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val collectionRunId: Long,
    val pageNo: Int,
    val targetId: Long?,
    val targetPageCount: Int?,
    val itemCount: Int,
    val savedAt: OffsetDateTime,
)

data class BidNoticeResultLogicalPageQuery(
    val collectionRunId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val requestScope: BidNoticeResultRequestScope,
    val pageNo: Int,
    val targetId: Long?,
)

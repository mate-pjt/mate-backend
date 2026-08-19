package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** DB에 보존된 기초금액 원문이다. */
data class BidNoticeBaseAmountSourcePayloadResult(
    val id: Long,
    val processingJobId: Long,
    val collectionRunId: Long,
    val collectionOperation: NaraCollectionRunOperation,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val businessType: BidType,
    val requestScope: BidNoticeBaseAmountRequestScope,
    val requestKey: String,
    val requestParams: JsonNode,
    val targetBidNoticeId: Long?,
    val requestedBidNtceNo: String?,
    val requestedBidNtceOrd: String?,
    val manualCollectionRequestId: Long? = null,
    val itemCount: Int,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
)

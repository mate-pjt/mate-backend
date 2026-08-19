package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** 공통 Job과 연결할 기초금액 원문 저장 값이다. */
data class BidNoticeBaseAmountSourcePayloadInsertCommand(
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
    val savedAt: OffsetDateTime,
)

package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.util.UUID

/** 기초금액 또는 A 전용 원문을 안전하게 접수하기 위한 application command다. */
data class BidNoticeBaseAmountSourcePayloadIngestCommand(
    val requestKey: String,
    val collectionRunId: Long,
    val collectionOperation: NaraCollectionRunOperation,
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val businessType: BidType,
    val requestScope: BidNoticeBaseAmountRequestScope,
    val pageNo: Int?,
    val targetBidNoticeId: Long?,
    val requestedBidNtceNo: String?,
    val requestedBidNtceOrd: String?,
    val nextCheckAt: OffsetDateTime? = null,
    val manualCollectionRequestId: Long? = null,
    val manualProcessingToken: UUID? = null,
    val requestParams: JsonNode,
    val fetchedAt: OffsetDateTime,
    val payloadJson: JsonNode,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

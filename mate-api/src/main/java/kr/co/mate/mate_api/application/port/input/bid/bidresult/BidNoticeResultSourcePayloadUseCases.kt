package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** Pipeline이 전달한 BID_RESULT 원문 한 page를 공통 Job과 함께 접수한다. */
fun interface BidNoticeResultSourcePayloadIngestionUseCase {
    fun ingest(command: BidNoticeResultSourcePayloadIngestCommand): BidNoticeResultSourcePayloadIngestResult
}

data class BidNoticeResultSourcePayloadIngestCommand(
    val source: String,
    val sourceOperation: BidNoticeResultSourceOperation,
    val requestScope: BidNoticeResultRequestScope,
    val businessType: BidType,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val collectionRunId: Long,
    val collectionOperation: NaraCollectionRunOperation,
    val pageNo: Int,
    val targetId: Long?,
    val targetPageCount: Int?,
)

data class BidNoticeResultSourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val duplicate: Boolean,
)

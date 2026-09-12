package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** Pipeline이 전달한 BID_RESULT 원문 한 page를 공통 Job과 함께 접수한다. */
fun interface BidNoticeResultSourcePayloadIngestionUseCase {
    /**
     * 원문과 관련 수신 상태를 같은 transaction에서 멱등 저장한다.
     * @param command bound 실행은 원래 rangeOwnership을 전달하며 기존 대상·수동·재확인 계약도 별도로 검산한다.
     * @return 원문·Job·대상 page의 실제 접수 결과이며 정규화 완료를 의미하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 현재 처리권·대상·멱등 내용 오류는 전체 rollback한다.
     */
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
    val rangeOwnership: NaraRangeWriteOwnership? = null,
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

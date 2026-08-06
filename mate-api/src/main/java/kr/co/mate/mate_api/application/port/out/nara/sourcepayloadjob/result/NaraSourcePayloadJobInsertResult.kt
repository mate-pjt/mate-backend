package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/**
 * requestKey를 기준으로 새로 만들거나 기존 값을 찾은 공통 처리 Job이다.
 */
data class NaraSourcePayloadJobInsertResult(
    val jobId: Long,
    val payloadType: NaraSourcePayloadType,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val duplicate: Boolean,
    val deletedAt: OffsetDateTime?,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
    val queryType: NaraBidNoticeQueryType? = null,
    val pageNo: Int? = null,
    val businessType: BidType? = null,
)

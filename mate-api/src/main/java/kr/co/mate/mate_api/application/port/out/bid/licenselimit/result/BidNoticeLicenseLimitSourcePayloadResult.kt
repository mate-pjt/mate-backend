package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * DB에 저장된 면허제한 원문 snapshot을 application service로 돌려줄 때 사용하는 result다.
 */
data class BidNoticeLicenseLimitSourcePayloadResult(
    val id: Long,
    val requestKey: String,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
    val status: BidNoticeLicenseLimitSourcePayloadStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val errorMessage: String?,
    val duplicate: Boolean,
)

package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 면허제한 원문 snapshot을 DB에 처음 저장할 때 사용하는 command다.
 */
data class BidNoticeLicenseLimitSourcePayloadInsertCommand(
    val processingJobId: Long,
    val source: String,
    val operation: String,
    val requestKey: String,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val itemCount: Int,
    val savedAt: OffsetDateTime,
    val requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
    val collectionRunId: Long? = null,
    val collectionOperation: NaraCollectionRunOperation? = null,
)

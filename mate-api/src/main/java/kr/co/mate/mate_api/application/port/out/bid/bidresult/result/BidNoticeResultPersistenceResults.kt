package kr.co.mate.mate_api.application.port.out.bid.bidresult.result

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

data class BidNoticeResultSourcePayloadRecord(
    val id: Long,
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
    val collectionTargetId: Long?,
    val targetPageCount: Int?,
    val itemCount: Int,
)

data class BidNoticeResultLockedTarget(
    val id: Long,
    val collectionRunId: Long,
    val targetStage: BidNoticeResultTargetStage,
    val sourceOperation: BidNoticeResultSourceOperation,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val bidResultId: Long?,
    val bidClassificationNo: String?,
    val rebidNo: String?,
    val businessType: BidType,
    val directRequestKey: String,
    val expectedPayloadCount: Int?,
    val outcome: String,
)

data class BidNoticeResultParentNotice(
    val id: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
)

enum class BidNoticeResultProjectionApplyResult {
    APPLIED,
    DUPLICATE,
    SUPERSEDED,
}

enum class BidNoticeResultWholeSetFinalizeResult {
    NOT_APPLICABLE,
    WAITING,
    BLOCKED_BY_PAGE_FAILURE,
    CONTRACT_CONFLICT,
    APPLIED,
    DUPLICATE,
    SUPERSEDED,
}

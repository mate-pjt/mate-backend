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

/**
 * 한 종류의 결과 원문을 저장한 결론과 이번 처리에서 처음 공개된 실행을 함께 돌려준다.
 *
 * 이미 공개된 결과를 보강하거나 같은 원문을 다시 처리한 경우 `completedResultIds`는 비어 있다.
 *
 * @property decision 원문이 실제 반영됐는지, 같은 내용인지, 더 오래된 내용인지 구분한 결론
 * @property completedResultIds 저장 전에는 없거나 미공개였고 저장 뒤 처음 공개 가능해진 결과 실행 ID
 */
data class BidNoticeResultProjectionOutcome(
    val decision: BidNoticeResultProjectionApplyResult,
    val completedResultIds: Set<Long> = emptySet(),
)

enum class BidNoticeResultWholeSetFinalizeResult {
    NOT_APPLICABLE,
    WAITING,
    BLOCKED_BY_PAGE_FAILURE,
    CONTRACT_CONFLICT,
    APPLIED,
    DUPLICATE,
    SUPERSEDED,
}

/**
 * 여러 페이지를 모두 확인해 저장한 결론과 이번 처리에서 처음 공개된 실행을 함께 돌려준다.
 *
 * 아직 페이지가 덜 왔거나, 실패·충돌·중복·과거 원문이면 `completedResultIds`는 비어 있다.
 *
 * @property decision 전체 페이지를 저장할 수 있었는지 나타내는 결론
 * @property completedResultIds 예비가격 저장으로 처음 공개 가능해진 결과 실행 ID
 */
data class BidNoticeResultWholeSetOutcome(
    val decision: BidNoticeResultWholeSetFinalizeResult,
    val completedResultIds: Set<Long> = emptySet(),
)

package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunTarget
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.OffsetDateTime

/** 생성되거나 멱등 조회된 자동 재확인 Run과 확정 대상을 반환하는 HTTP 응답이다. */
@Schema(description = "기초금액 자동 재확인 Run 생성 결과")
data class BidNoticeBaseAmountRecheckRunCreateResponse(
    val collectionRunId: Long?,
    val collectionRunKey: String,
    val runStatus: NaraCollectionRunStatus?,
    val operationStatus: NaraCollectionRunOperationStatus?,
    val selectedTargetCount: Int,
    val targets: List<BidNoticeBaseAmountRecheckRunTargetResponse>,
    val duplicate: Boolean,
)

/** Pipeline이 나라장터 단건 호출에 사용할 확정 snapshot 대상이다. */
data class BidNoticeBaseAmountRecheckRunTargetResponse(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val nextCheckAt: OffsetDateTime,
    val requestKey: String,
)

/** application result를 HTTP 응답으로 변환한다. */
fun BidNoticeBaseAmountRecheckRunCreateResult.toResponse(): BidNoticeBaseAmountRecheckRunCreateResponse =
    BidNoticeBaseAmountRecheckRunCreateResponse(
        collectionRunId = collectionRunId,
        collectionRunKey = collectionRunKey,
        runStatus = runStatus,
        operationStatus = operationStatus,
        selectedTargetCount = targets.size,
        targets = targets.map { it.toResponse() },
        duplicate = duplicate,
    )

private fun BidNoticeBaseAmountRecheckRunTarget.toResponse() =
    BidNoticeBaseAmountRecheckRunTargetResponse(
        bidNoticeId = bidNoticeId,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        targetType = targetType,
        businessType = businessType,
        nextCheckAt = nextCheckAt,
        requestKey = requestKey,
    )

package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime
import java.util.UUID

@Schema(description = "운영자 기초금액/A 일회성 수집 요청 생성 결과")
data class BidNoticeBaseAmountManualCollectionCreateResponse(
    val requestId: Long,
    val manualExecutionId: UUID,
    val status: BidNoticeBaseAmountManualCollectionStatus,
    val collectionRunId: Long,
    val duplicate: Boolean,
)

fun BidNoticeBaseAmountManualCollectionCreateResult.toResponse(): BidNoticeBaseAmountManualCollectionCreateResponse =
    BidNoticeBaseAmountManualCollectionCreateResponse(
        requestId = requestId,
        manualExecutionId = manualExecutionId,
        status = status,
        collectionRunId = collectionRunId,
        duplicate = duplicate,
    )

@Schema(description = "처리권을 아직 획득하지 않은 수동 수집 요청 목록")
data class BidNoticeBaseAmountManualCollectionPendingResponse(
    val requests: List<BidNoticeBaseAmountManualCollectionPendingItemResponse>,
)

data class BidNoticeBaseAmountManualCollectionPendingItemResponse(
    val requestId: Long,
    val createdAt: OffsetDateTime,
)

fun BidNoticeBaseAmountManualCollectionPendingResult.toResponse(): BidNoticeBaseAmountManualCollectionPendingResponse =
    BidNoticeBaseAmountManualCollectionPendingResponse(
        requests =
            requests.map {
                BidNoticeBaseAmountManualCollectionPendingItemResponse(
                    requestId = it.requestId,
                    createdAt = it.createdAt,
                )
            },
    )

/** 처리권 획득 성공 시 MAT-111이 호출할 공고와 업무 유형을 함께 반환한다. */
@Schema(description = "수동 수집 처리권 획득 결과")
data class BidNoticeBaseAmountManualCollectionClaimResponse(
    val requestId: Long,
    val claimed: Boolean,
    val collectionRunId: Long?,
    val bidNoticeId: Long?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val targetType: BidNoticeBaseAmountCollectionTargetType?,
    val businessType: BidType?,
    val requestKey: String?,
    val processingToken: UUID?,
)

/** application claim 결과를 내부 Pipeline 응답으로 변환한다. */
fun BidNoticeBaseAmountManualCollectionClaimResult.toResponse(): BidNoticeBaseAmountManualCollectionClaimResponse =
    BidNoticeBaseAmountManualCollectionClaimResponse(
        requestId = requestId,
        claimed = claimed,
        collectionRunId = collectionRunId,
        bidNoticeId = bidNoticeId,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        targetType = targetType,
        businessType = businessType,
        requestKey = requestKey,
        processingToken = processingToken,
    )

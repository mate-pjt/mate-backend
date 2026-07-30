package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import java.time.OffsetDateTime

@Schema(description = "기초금액/A 단건 호출 기술 실패 반영 결과")
data class BidNoticeBaseAmountCollectionFailureReportResponse(
    val requestKey: String,
    val duplicate: Boolean,
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus,
    val consecutiveFailureCount: Int,
    val technicalRetryAt: OffsetDateTime?,
    val needsReviewAt: OffsetDateTime?,
)

fun BidNoticeBaseAmountCollectionFailureReportResult.toResponse(): BidNoticeBaseAmountCollectionFailureReportResponse =
    BidNoticeBaseAmountCollectionFailureReportResponse(
        requestKey = requestKey,
        duplicate = duplicate,
        technicalStatus = technicalStatus,
        consecutiveFailureCount = consecutiveFailureCount,
        technicalRetryAt = technicalRetryAt,
        needsReviewAt = needsReviewAt,
    )

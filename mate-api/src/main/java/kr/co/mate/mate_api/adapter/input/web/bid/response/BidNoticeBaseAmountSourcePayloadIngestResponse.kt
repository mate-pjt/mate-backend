package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/** 기초금액 원문과 공통 Job의 안전한 접수 결과다. */
@Schema(description = "나라장터 기초금액/A 원문 접수 결과")
data class BidNoticeBaseAmountSourcePayloadIngestResponse(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val duplicate: Boolean,
)

fun BidNoticeBaseAmountSourcePayloadIngestResult.toResponse(): BidNoticeBaseAmountSourcePayloadIngestResponse =
    BidNoticeBaseAmountSourcePayloadIngestResponse(
        sourcePayloadId,
        requestKey,
        status,
        receivedItemCount,
        succeededItemCount,
        failedItemCount,
        excludedItemCount,
        duplicate,
    )

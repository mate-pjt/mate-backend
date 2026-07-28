package kr.co.mate.mate_api.application.port.input.bid.baseamount

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/** 기초금액 원문과 공통 Job의 접수 결과다. */
data class BidNoticeBaseAmountSourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val duplicate: Boolean,
)

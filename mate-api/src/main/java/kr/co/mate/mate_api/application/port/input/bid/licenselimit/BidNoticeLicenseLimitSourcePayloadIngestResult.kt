package kr.co.mate.mate_api.application.port.input.bid.licenselimit

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/**
 * 면허제한 원문과 공통 처리 Job의 접수 결과다.
 */
data class BidNoticeLicenseLimitSourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val receivedItemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val duplicate: Boolean,
)

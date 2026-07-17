package kr.co.mate.mate_api.application.port.input.bid.bidnoticelist

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

data class BidNoticeListSourcePayloadIngestResult(
    val id: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val duplicate: Boolean,
)

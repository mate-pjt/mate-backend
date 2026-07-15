package kr.co.mate.mate_api.application.port.input.bid.sourcepayload

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

data class NaraSourcePayloadIngestResult(
    val id: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val duplicate: Boolean,
)

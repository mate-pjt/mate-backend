package kr.co.mate.mate_api.application.port.input.bid.sourcepayload

import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus

data class NaraSourcePayloadIngestResult(
    val id: Long,
    val requestKey: String,
    val status: SourcePayloadStatus,
    val duplicate: Boolean,
)

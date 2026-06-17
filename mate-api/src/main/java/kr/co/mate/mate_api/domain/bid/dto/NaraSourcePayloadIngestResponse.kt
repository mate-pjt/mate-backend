package kr.co.mate.mate_api.domain.bid.dto

import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus

data class NaraSourcePayloadIngestResponse(
    val id: Long,
    val requestKey: String,
    val status: SourcePayloadStatus,
    val duplicate: Boolean,
)

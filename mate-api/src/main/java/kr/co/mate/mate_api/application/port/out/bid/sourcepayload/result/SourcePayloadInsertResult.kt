package kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result

import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus

data class SourcePayloadInsertResult(
    val id: Long,
    val requestKey: String,
    val status: SourcePayloadStatus,
    val duplicate: Boolean,
)

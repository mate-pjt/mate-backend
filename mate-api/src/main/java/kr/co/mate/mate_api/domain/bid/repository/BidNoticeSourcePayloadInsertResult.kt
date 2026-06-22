package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus

data class BidNoticeSourcePayloadInsertResult(
    val id: Long,
    val requestKey: String,
    val status: SourcePayloadStatus,
    val duplicate: Boolean,
)

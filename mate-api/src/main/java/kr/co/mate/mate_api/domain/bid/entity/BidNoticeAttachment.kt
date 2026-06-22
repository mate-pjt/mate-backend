package kr.co.mate.mate_api.domain.bid.entity

class BidNoticeAttachment(
    val bidNotice: BidNotice,
    val fileName: String,
    val fileUrl: String,
)

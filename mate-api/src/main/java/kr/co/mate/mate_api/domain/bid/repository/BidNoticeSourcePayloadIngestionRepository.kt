package kr.co.mate.mate_api.domain.bid.repository

interface BidNoticeSourcePayloadIngestionRepository {
    fun insertIfAbsent(command: BidNoticeSourcePayloadInsertCommand): BidNoticeSourcePayloadInsertResult
}

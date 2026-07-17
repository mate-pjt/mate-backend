package kr.co.mate.mate_api.application.port.input.bid.bidnoticelist

interface BidNoticeListSourcePayloadIngestionUseCase {
    fun ingest(command: BidNoticeListSourcePayloadIngestCommand): BidNoticeListSourcePayloadIngestResult
}

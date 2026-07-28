package kr.co.mate.mate_api.application.port.input.bid.baseamount

/** 나라장터 기초금액과 A 전용 원문을 공통 Job으로 접수하는 진입점이다. */
fun interface BidNoticeBaseAmountSourcePayloadIngestionUseCase {
    fun ingest(command: BidNoticeBaseAmountSourcePayloadIngestCommand): BidNoticeBaseAmountSourcePayloadIngestResult
}

package kr.co.mate.mate_api.application.port.input.bid.participationregion

/**
 * 나라장터 참가가능지역 원문 JSON을 저장하고 비동기 정규화를 요청하는 use case다.
 */
interface BidNoticeParticipationRegionSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey를 멱등 처리하며, 신규 저장 데이터만 commit 이후 정규화 대상으로 전달한다.
     */
    fun ingest(command: BidNoticeParticipationRegionSourcePayloadIngestCommand): BidNoticeParticipationRegionSourcePayloadIngestResult
}

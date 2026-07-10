package kr.co.mate.mate_api.application.port.input.bid.participationregion

/**
 * 저장된 참가가능지역 원문 JSON을 공고별 참가가능지역 row로 정규화하는 use case다.
 */
interface BidNoticeParticipationRegionSourcePayloadProcessingUseCase {
    /**
     * 저장 데이터 id를 기준으로 원문 JSON을 다시 읽고 정규화를 실행한다.
     */
    fun process(sourcePayloadId: Long): BidNoticeParticipationRegionSourcePayloadProcessResult
}

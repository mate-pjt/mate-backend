package kr.co.mate.mate_api.application.port.input.bid.participationregion

/**
 * 나라장터 참가가능지역 원문 JSON을 저장하고 비동기 정규화를 요청하는 use case다.
 */
interface BidNoticeParticipationRegionSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey를 멱등 처리하며, 신규 저장 데이터만 commit 이후 정규화 대상으로 전달한다.
     * @param command 원문 및 실제 run, bound일 때 원래 rangeOwnership다.
     * @return 기존 또는 새 원문/job의 접수 결과이며 정규화 완료가 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException bound owner 누락·만료·연계 충돌은 원문/job 저장을 함께 취소한다.
     */
    fun ingest(command: BidNoticeParticipationRegionSourcePayloadIngestCommand): BidNoticeParticipationRegionSourcePayloadIngestResult
}

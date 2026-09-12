package kr.co.mate.mate_api.application.port.input.bid.baseamount

/** 나라장터 기초금액과 A 전용 원문을 공통 Job으로 접수하는 진입점이다. */
fun interface BidNoticeBaseAmountSourcePayloadIngestionUseCase {
    /**
     * 원문과 관련 수신 상태를 같은 transaction에서 멱등 저장한다.
     * @param command bound 실행은 원래 rangeOwnership을 전달하며 기존 대상·수동·재확인 계약도 별도로 검산한다.
     * @return 실제 원문·Job 접수 결과이며 정규화 완료를 의미하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 현재 처리권·대상·멱등 내용 오류는 전체 rollback한다.
     */
    fun ingest(command: BidNoticeBaseAmountSourcePayloadIngestCommand): BidNoticeBaseAmountSourcePayloadIngestResult
}

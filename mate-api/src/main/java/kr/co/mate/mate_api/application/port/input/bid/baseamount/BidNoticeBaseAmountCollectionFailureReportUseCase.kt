package kr.co.mate.mate_api.application.port.input.bid.baseamount

/** 나라장터 단건 호출의 최종 기술 실패를 멱등하게 기록한다. */
fun interface BidNoticeBaseAmountCollectionFailureReportUseCase {
    /**
     * 자동·수동 단건 수집의 최종 실패를 기록한다. 수동 요청이라면 실제 공고 수집이 실패했다는 기록도 공개 여부 판단에 반영한다.
     * 이미 실패한 같은 수동 요청도 기존 완료 시각의 근거를 다시 검증해 누락된 공개 반영을 복구하며 요청 상태는 덮어쓰지 않는다.
     * 최초 상세 대상은 INITIAL 선택과 null nextCheckAt을 검산하며 기존 자동 재확인 대상은 실제 예약 시각을 유지한다.
     * 범위 수집 실행은 원래 rangeOwnership가 필수이고 같은 transaction에서 현재 처리권·단계·대상 귀속을 확인한다.
     *
     * @param command 실패한 수집 실행, 공고와 수집 종류, 이 요청을 처리할 권한, 외부에 노출해도 되는 오류 정보
     * @return 저장된 기술 실패 상태와 동일 실패 보고의 재처리 여부
     * @throws kr.co.mate.mate_api.global.exception.MateException 처리권·선택 원인·대상·요청 내용 불일치는 저장하지 않는다.
     */
    fun report(command: BidNoticeBaseAmountCollectionFailureReportCommand): BidNoticeBaseAmountCollectionFailureReportResult
}

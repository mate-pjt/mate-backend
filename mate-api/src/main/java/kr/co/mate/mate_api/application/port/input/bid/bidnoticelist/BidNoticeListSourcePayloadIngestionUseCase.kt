package kr.co.mate.mate_api.application.port.input.bid.bidnoticelist

/** 목록 원문을 수락해 비동기 정상화 Job과 연결한다. */
interface BidNoticeListSourcePayloadIngestionUseCase {
    /**
     * 원문 metadata를 준비한 뒤 원문·Job·증거를 원자적으로 저장한다.
     * @param command 아직 수락하지 않은 원본 목록 응답과 요청 조건이다.
     * @return 재전송은 기존 결과를 반환하며 legacy에는 증거를 소급 생성하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException opt-in 실행의 페이지 키·원문 변경은 409다.
     * bound run은 최초 owner와 고정 요청 범위가 필요하다. 만료·reset·terminal owner의 중복도 NRC015로 거절하며
     * 기존 접수 여부는 progress 조회로 확인한다. 준비 자료·고정 범위 불일치는 NRC010이며 원천 실패 확정이 아니다.
     * 실제 RC 읽기-쓰기 TX가 아니면 NRC016이다. 정상 요청의 오류 응답은 근거로 수락하되 완료 인증과 구별한다.
     */
    fun ingest(command: BidNoticeListSourcePayloadIngestCommand): BidNoticeListSourcePayloadIngestResult
}

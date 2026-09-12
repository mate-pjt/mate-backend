package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 최초 claim의 고정 마감 안에서 현재 lease만 갱신하는 내부 경계다. 작업자 교체나 외부 호출은 하지 않는다. */
fun interface NaraRangeLeaseRenewalUseCase {
    /**
     * 유효한 작업자의 다음 한 개 갱신을 수락하거나 마지막 완전 동일 요청을 복원한다.
     * @param command 서버 준비 identity와 같은 갱신 재전송에서 보존한 sequence/key다.
     * @return 마지막 replay는 만료·예약 해제·reset 뒤에도 원래 수락 결과이며 현재 상태를 별도로 제공한다.
     * 최초 claim의 시각·전체 마감·generation은 바꾸지 않는다. lease 값이 같아도 수락 sequence는 진행한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException identity/계획 손상, 마지막보다 오래된 요청,
     * 건너뛴 순서, 다른 key 또는 신규 쓰기 조건 위반은 거절한다. 과거 replay 거절은 실행 실패 증거가 아니다.
     */
    fun renew(command: NaraRangeLeaseRenewalCommand): NaraRangeLeaseRenewalResult
}

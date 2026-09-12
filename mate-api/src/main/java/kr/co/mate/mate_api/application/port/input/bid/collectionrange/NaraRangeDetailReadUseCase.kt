package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 완료된 목록의 실행 membership만 상세 수집 소비자에게 제공한다. 원천 조회와 상태 변경은 하지 않는다. */
fun interface NaraRangeDetailReadUseCase {
    /**
     * 불변 연결을 같은 RR snapshot에서 대조하고 ID 오름차순으로 공고를 읽는다.
     * @param query 실제 요청·대상·시도와 양수 cursor, 1~1000건의 페이지 크기다.
     * @return 마지막 페이지의 다음 cursor는 null이다. 빈 목록은 조회 완료일 뿐 상세 정상 빈 응답이 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력 오류, 연결 없음·충돌·손상,
     * 목록 미완료 또는 상세 목적이 아닌 요청은 거절한다. 만료된 시도의 읽기도 새로운 처리권을 주지 않는다.
     */
    fun notices(query: NaraRangeNoticesQuery): NaraRangeNoticesResult
}

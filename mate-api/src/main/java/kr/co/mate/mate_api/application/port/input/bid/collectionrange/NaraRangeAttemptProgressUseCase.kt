package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 기존 시도·lease·접수 원문 현황을 한 읽기 시점으로 확인한다. 준비·갱신이나 외부 호출은 하지 않는다. */
fun interface NaraRangeAttemptProgressUseCase {
    /**
     * 외부 transaction의 격리와 무관한 독립 read-only RR에서 현황을 읽는다.
     * @param query 이미 발급된 요청·대상·시도 ID다. 현재 처리권이나 새 쓰기 허가를 요청하는 값이 아니다.
     * @return PREPARED의 claim/lease/run/snapshot은 null이다. 만료·비활성·과거 포인터도 이력과 현재 상태를 구별한다.
     * 페이지 부재는 진행 중인 원문 저장의 종료를 보장하지 않으며 원천 재호출 허가가 아니다.
     * operationStates는 PREPARED에서만 null이고, 연결된 run은 요청에 고정한 모든 단계의 실제 저장 상태를 반환한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 잘못된 입력 NRC001, 없음 NRC009,
     * 다른 identity 조합 NRC011, 저장 손상 NRC010, 접수 현황 상한 초과 NRC002다.
     */
    fun getProgress(query: NaraRangeAttemptProgressQuery): NaraRangeAttemptProgressResult
}

package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/** 나라장터 수집 실행 작업의 완료 준비 상태를 조회하는 입력 포트다. */
fun interface NaraCollectionRunOperationReadinessUseCase {
    /**
     * 공통 Job 상태와 작업별 0건 규칙을 조합한 완료 준비 상태를 반환한다.
     * @param query 확인할 수집 실행과 작업이다.
     * @return snapshot이며 opt-in 목록은 페이지·정상 저장이 모두 충족되어야 readyToComplete다. INVALID는 동일 run 대기를 중단할 영구 오류이며 legacy coverage는 LEGACY_UNVERIFIED다.
     */
    fun getReadiness(query: NaraCollectionRunOperationReadinessQuery): NaraCollectionRunOperationReadinessResult
}

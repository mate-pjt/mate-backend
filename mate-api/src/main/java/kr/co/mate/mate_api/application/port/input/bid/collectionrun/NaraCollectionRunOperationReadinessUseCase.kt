package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/** 나라장터 수집 실행 작업의 완료 준비 상태를 조회하는 입력 포트다. */
fun interface NaraCollectionRunOperationReadinessUseCase {
    /** 공통 Job 상태와 작업별 0건 규칙을 조합한 완료 준비 상태를 반환한다. */
    fun getReadiness(query: NaraCollectionRunOperationReadinessQuery): NaraCollectionRunOperationReadinessResult
}

package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/**
 * 수집 실행 안의 특정 작업을 완료 처리하는 use case다.
 */
interface NaraCollectionRunOperationCompleteUseCase {
    /**
     * 수집 작업을 완료로 기록하고, 공고별 수집이 실제로 끝났다는 기록이 있으면 사용자 공개 여부 판단에도 반영한다.
     *
     * 이미 종료된 작업도 현재 저장된 근거를 다시 검증해 누락된 공개 반영을 복구하며, 어느 단계든 실패하면 완료 기록을 남기지 않는다.
     *
     * @param command 완료할 수집 실행과 작업
     * @return 저장된 작업·전체 실행 상태, 공고별 처리 건수, 이미 처리한 요청이었는지 여부
     */
    fun complete(command: NaraCollectionRunOperationCompleteCommand): NaraCollectionRunOperationCompleteResult
}

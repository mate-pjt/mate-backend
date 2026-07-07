package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/**
 * 수집 실행 안의 특정 작업을 완료 처리하는 use case다.
 */
interface NaraCollectionRunOperationCompleteUseCase {
    /**
     * 작업 완료를 기록하고 필요한 후처리를 수행한다.
     */
    fun complete(command: NaraCollectionRunOperationCompleteCommand): NaraCollectionRunOperationCompleteResult
}

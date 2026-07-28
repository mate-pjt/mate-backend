package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/** 수집 작업을 최종 실패로 닫고 시작되지 않았거나 진행 중인 후속 작업을 종료한다. */
fun interface NaraCollectionRunOperationFailureUseCase {
    fun fail(command: NaraCollectionRunOperationFailureCommand): NaraCollectionRunOperationFailureResult
}

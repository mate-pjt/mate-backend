package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/** 수집 작업을 최종 실패로 닫고 시작되지 않았거나 진행 중인 후속 작업을 종료한다. */
fun interface NaraCollectionRunOperationFailureUseCase {
    /**
     * 작업 실패와 시작할 수 없게 된 후속 작업을 기록한다. 실패한 작업에서 공고별 실제 수집 시도가 확인될 때만 공개 여부 판단에 반영한다.
     *
     * 작업 전체의 실패 기록만 있고 공고별 실제 시도 기록이 없으면 공개 여부는 바꾸지 않는다. 같은 요청이 다시 와도 저장된 기록을 다시 확인한다.
     *
     * @param command 실패할 수집 실행·작업과 외부 노출에 안전한 오류 정보
     * @return 저장된 작업·전체 실행 상태, 함께 종료된 후속 작업, 이미 처리한 요청이었는지 여부
     */
    fun fail(command: NaraCollectionRunOperationFailureCommand): NaraCollectionRunOperationFailureResult
}

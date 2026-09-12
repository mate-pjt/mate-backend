package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/** 수집 작업을 최종 실패로 닫고 시작되지 않았거나 진행 중인 후속 작업을 종료한다. */
fun interface NaraCollectionRunOperationFailureUseCase {
    /**
     * 작업 실패와 시작할 수 없게 된 후속 작업을 기록한다. 실패한 작업에서 공고별 실제 수집 시도가 확인될 때만 공개 여부 판단에 반영한다.
     *
     * 작업 전체의 실패 기록만 있고 공고별 실제 시도 기록이 없으면 공개 여부는 바꾸지 않는다. 같은 요청이 다시 와도 저장된 기록을 다시 확인한다.
     * 명시적 목록 증거 계획이 있으면 실패 확정 시 이미 조회·저장을 모두 마친 그룹의 근거만 보존하며, 아직 처리 중인 그룹을 소급 인증하지 않는다.
     * bound run은 상세 포함 전용 경계에서 전달한 원래 rangeOwnership가 있어야 하며 없으면 NRC015로 거절한다.
     * 같은 owner의 현재 예약·lease·reset을 실패 저장 전후 검산한다. 상세 실패는 의존하지 않는 다른 상세 단계를 닫지 않는다.
     *
     * @param command 실패할 수집 실행·작업과 외부 노출에 안전한 오류 정보
     * @return 저장된 작업·전체 실행 상태, 함께 종료된 후속 작업, 이미 처리한 요청이었는지 여부
     */
    fun fail(command: NaraCollectionRunOperationFailureCommand): NaraCollectionRunOperationFailureResult
}

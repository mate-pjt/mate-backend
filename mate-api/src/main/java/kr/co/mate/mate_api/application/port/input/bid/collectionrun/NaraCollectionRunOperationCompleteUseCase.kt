package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/**
 * 수집 실행 안의 특정 작업을 완료 처리하는 use case다.
 */
interface NaraCollectionRunOperationCompleteUseCase {
    /**
     * 수집 작업을 완료로 기록하고, 공고별 수집이 실제로 끝났다는 기록이 있으면 사용자 공개 여부 판단에도 반영한다.
     *
     * 이미 종료된 작업도 현재 저장된 근거를 다시 검증해 누락된 공개 반영을 복구하며, 어느 단계든 실패하면 완료 기록을 남기지 않는다.
     * bound run은 상세 포함 전용 경계에서 전달한 원래 rangeOwnership가 있어야 하며 없으면 NRC015로 거절한다.
     * 처리권이 있어도 등록 단계·선행 목록·현재 예약·lease·reset을 검산하고 완료 뒤 같은 처리권을 다시 확인한다.
     *
     * @param command 완료할 수집 실행과 작업
     * @return 저장된 작업·전체 실행 상태, 공고별 처리 건수, 이미 처리한 요청이었는지 여부
     * @throws kr.co.mate.mate_api.global.exception.MateException opt-in 목록의 미완료 증거는 NCC004/409, 불변 원문·정규화 실패는 NCC005/409다. 근거 성공과 작업 완료는 함께 확정한다.
     */
    fun complete(command: NaraCollectionRunOperationCompleteCommand): NaraCollectionRunOperationCompleteResult
}

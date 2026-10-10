package kr.co.mate.mate_api.application.port.input.industry.sync

/** 모든 페이지의 관측을 검산한 뒤 한 회차의 관계 집합을 원자적으로 게시한다. */
interface IndustryMasterSyncCompletionUseCase {
    /**
     * 같은 회차의 기본 이름으로 빈 관계 이름만 보완하고 완결성이 확인된 집합만 게시한다.
     * @param command 양수 회차 ID와 비음수 예상 변경 번호
     * @return 준비 중이면 INCOMPLETE, 검산 불가면 BLOCKED, 원자 반영 완료면 APPLIED.
     * 이미 APPLIED이면 유효한 예상 번호와 무관하게 저장된 결과를 먼저 반환한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 형식 I004, 미존재 I005,
     * 준비 후 입력 변경 I011, 최초 등록 기준 회차가 현재와 달라짐 I012. 충돌 시 자동 재기준화하지 않는다.
     */
    fun complete(command: IndustryMasterSyncCompletionCommand): IndustryMasterSyncRunResult
}

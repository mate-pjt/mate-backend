package kr.co.mate.mate_api.application.port.input.industry.sync

/** FULL 등록과 현재 처리 준비 상태를 제공한다. 페이지 처리는 관계 게시를 뜻하지 않는다. */
interface IndustryMasterSyncRunUseCase {
    /**
     * 새 실행의 고정 조건과 최신 전체·부분 게시 baseline을 기록한다.
     * @param command 실제 producer 실행 key와 고정 FULL 조건
     * @return 같은 key/조건이면 최초 회차와 baseline을 반환한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 잘못된 조건 I004, 기존 key의 다른 조건 I006
     */
    fun register(command: IndustryMasterSyncRunCommand): IndustryMasterSyncRunRegistrationResult

    /**
     * 현재 시도만 페이지 집계로 세고 과거 시도까지 포함해 변경 번호를 계산한다.
     * BLOCKED 검산 후 Job 이력이 바뀌면 새 검산 전에는 INCOMPLETE와 null 최종 집계다.
     * @param syncRunId 양수 회차 ID
     * @return 일관된 snapshot. 전체·부분 게시 상태는 영구 저장된 최종 집계를 재응답한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 양수가 아니면 I004, 없으면 I005
     */
    fun get(syncRunId: Long): IndustryMasterSyncRunResult
}

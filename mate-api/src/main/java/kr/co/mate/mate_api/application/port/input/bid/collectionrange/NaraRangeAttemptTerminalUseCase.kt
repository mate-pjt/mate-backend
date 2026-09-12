package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 범위 수집의 실제 목록 완료·실패와 불변 결과를 하나의 transaction에서 확정한다. */
interface NaraRangeAttemptTerminalUseCase {
    /**
     * 같은 owner·typed 보고는 만료 후에도 최초 결과만 복원한다. 원천 최종 실패는 인증된 internal worker의 보고를 신뢰한다.
     * @param command 불변 시도/처리권과 최대 6개 중복 없는 그룹 보고다. 미보고 그룹을 실패로 간주하지 않는다.
     * @return DB 정밀도로 저장된 영수증이다. NEEDS_REVIEW 종료는 성공을 뜻하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 형식 NRC001, 없음 NRC009, 손상 NRC010,
     * 소속/다른 보고 NRC011, 최초 확정 처리권 NRC015, 실제 TX NRC016이다. 성공 요청의 미완료/잘못된 근거는 NCC004/NCC005다.
     */
    fun terminate(command: NaraRangeAttemptTerminalCommand): NaraRangeAttemptTerminalResult
}

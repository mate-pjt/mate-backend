package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 외부 dispatch 전에 실제 시도 identity를 준비하는 내부 경계다. 외부 호출이나 source 수집은 수행하지 않는다. */
fun interface NaraRangeAttemptPreparationUseCase {
    /**
     * 접수된 target에 최초 한 개의 시도를 준비한다.
     * @param command 실제 target ID이며 범위를 바꾸는 입력은 없다.
     * @return 기존 시도가 있으면 최초 identity를 복원한다. PREPARED의 runId는 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 대상 없음·연계 손상·비활성·신규 준비 기한 초과면 거절한다.
     */
    fun prepare(command: NaraRangeAttemptPrepareCommand): NaraRangeAttemptResult
}

/** 최초 claim과 같은 논리 작업자의 응답 유실 복원을 소유한다. takeover와 lease 연장은 제공하지 않는다. */
fun interface NaraRangeAttemptClaimUseCase {
    /**
     * 서버 준비 identity에 strict run을 한 번 연결한다. 제출 확인보다 일찍 도착해도 준비된 identity를 대조한다.
     * @param command 같은 DAG task 재시도에서 복원한 동일 claimKey와 서버 준비 identity다.
     * @return 같은 key는 만료 후에도 최초 binding이며 현재 claimValidity는 별도로 확인해야 한다.
     * target RUNNING과 달리 기존 LIST operation PENDING은 유지한다. 이 결과는 아직 원문 쓰기 fence가 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 다른 key·identity 충돌·신규 기한 초과는 거절한다.
     * 최초 binding의 결정적 run key가 이미 존재하면 자동 입양하지 않고 전체 rollback한다.
     */
    fun claim(command: NaraRangeAttemptClaimCommand): NaraRangeAttemptResult
}

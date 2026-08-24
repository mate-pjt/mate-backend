package kr.co.mate.mate_api.application.port.input.auth

/** 스케줄러가 인증 데이터 cleanup 실행과 최종 실패 기록을 요청하는 입력 경계다. */
interface AuthCleanupUseCase {
    /** 설정된 최대 batch 횟수까지 backlog를 처리하고 commit된 누적 결과를 반환한다. */
    fun cleanup(): AuthCleanupResult

    /** scheduler가 잡은 최종 예외를 비밀값 없는 실패 유형으로 운영 로그에 기록한다. */
    fun recordFailure(errorType: String)
}

/** 한 cleanup 실행에서 commit된 batch 수와 작업별 누적 처리량이다. */
data class AuthCleanupResult(
    val executedBatches: Int,
    val maxBatchesReached: Boolean,
    val expiredPendingOAuthDeleted: Int,
    val expiredClaimedOAuthFailed: Int,
    val retainedOAuthDeleted: Int,
    val expiredSocialSignupsFailed: Int,
    val retainedSocialSignupsDeleted: Int,
    val expiredSessionsRevoked: Int,
    val sessionsDeleted: Int,
)

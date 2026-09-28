package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand

/** OAuth·소셜 가입·브라우저 session의 만료와 보존기간 삭제를 한정된 query로 수행하는 영속성 경계다. */
interface AuthCleanupPort {
    /** callback이 시작되지 않은 만료 OAuth 요청과 PKCE 암호문을 삭제한다. */
    fun deleteExpiredPendingOAuth(command: AuthCleanupBatchCommand): Int

    /** callback 처리 중 만료된 OAuth 요청을 FAILED terminal 상태로 끝낸다. */
    fun failExpiredClaimedOAuth(command: AuthCleanupBatchCommand): Int

    /**
     * 보존기간이 지난 인증 종료 기록 중 세션 완료 요청에 더는 쓰이지 않는 기록을 삭제한다.
     * @param command 삭제 기준 시각·OAuth 보존기간 경계·한 번에 삭제할 최대 건수
     * @return 삭제한 건수. 기준 시각에도 유효한 미소비 완료 대기는 보존하므로 대상이 없으면 0
     */
    fun deleteRetainedOAuth(command: AuthCleanupBatchCommand): Int

    /** 만료된 소셜 가입 ticket을 FAILED로 끝내고 digest를 제거한다. */
    fun failExpiredSocialSignups(command: AuthCleanupBatchCommand): Int

    /** retention을 지난 소셜 가입 terminal 거래를 삭제한다. */
    fun deleteRetainedSocialSignups(command: AuthCleanupBatchCommand): Int

    /** 절대 만료된 활성 WEB session을 REFRESH_TOKEN_EXPIRED로 폐기한다. */
    fun revokeExpiredSessions(command: AuthCleanupBatchCommand): Int

    /** retention을 지났고 replacement 이력으로 참조되지 않는 폐기 session을 삭제한다. */
    fun deleteRetainedSessions(command: AuthCleanupBatchCommand): Int
}

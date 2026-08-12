package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AuthCleanupBatchCommand

/** 인증 데이터별 상태 전이와 보존기간 삭제를 각각 한정된 query로 수행하는 영속성 경계다. */
interface AuthCleanupPort {
    /** SMTP 결과가 확정되지 않은 오래된 발송 요청을 SEND_FAILED로 끝낸다. */
    fun failStalePending(command: AuthCleanupBatchCommand): Int

    /** 유효시간이 지난 SENT challenge를 EXPIRED로 끝낸다. */
    fun expireSentChallenges(command: AuthCleanupBatchCommand): Int

    /** 절대 만료된 활성 WEB session을 REFRESH_TOKEN_EXPIRED로 폐기한다. */
    fun revokeExpiredSessions(command: AuthCleanupBatchCommand): Int

    /** retention을 지난 signup grant를 삭제한다. */
    fun deleteRetainedGrants(command: AuthCleanupBatchCommand): Int

    /** retention을 지났고 grant가 참조하지 않는 terminal challenge를 삭제한다. */
    fun deleteRetainedChallenges(command: AuthCleanupBatchCommand): Int

    /** retention을 지난 rate-limit counter를 삭제한다. */
    fun deleteRetainedCounters(command: AuthCleanupBatchCommand): Int

    /** retention을 지났고 replacement 이력으로 참조되지 않는 폐기 session을 삭제한다. */
    fun deleteRetainedSessions(command: AuthCleanupBatchCommand): Int
}

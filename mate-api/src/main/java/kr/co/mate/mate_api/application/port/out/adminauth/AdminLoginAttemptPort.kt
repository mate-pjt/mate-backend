package kr.co.mate.mate_api.application.port.out.adminauth

import kr.co.mate.mate_api.domain.adminauth.AdminLoginResult
import java.time.OffsetDateTime

/** 관리자 로그인 시도 기록을 남기고, IP별 최근 실패를 센다. 입력한 아이디·비밀번호는 받지 않는다. */
interface AdminLoginAttemptPort {
    /**
     * 한 IP의 최근 실패(FAILED, LOCKED)를 센다. 잠그지 않고 세므로 동시에 몰린 요청 몇 개가 한도를 조금 넘을 수 있다.
     * @param clientIp 요청 주소
     * @param since 이 시각 이후(포함)만 센다
     * @return 실패 수와 그중 가장 이른 시각
     */
    fun recentFailures(
        clientIp: String,
        since: OffsetDateTime,
    ): RecentLoginFailures

    /**
     * 시도 한 건을 남긴다. 로그인이 실패해도 같은 거래에서 commit된다.
     * @param adminAccountId 비밀번호가 있는 계정을 찾았을 때만 값
     * @param clientIp 요청 주소
     * @param result 시도 결과
     * @param now 서버가 정한 처리 시각
     */
    fun record(
        adminAccountId: Long?,
        clientIp: String,
        result: AdminLoginResult,
        now: OffsetDateTime,
    )
}

/** 한 IP의 최근 실패 수와 가장 이른 실패 시각(실패가 없으면 null)이다. */
data class RecentLoginFailures(
    val count: Int,
    val oldestAt: OffsetDateTime?,
)

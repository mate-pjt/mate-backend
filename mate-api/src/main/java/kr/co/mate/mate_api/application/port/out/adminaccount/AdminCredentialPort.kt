package kr.co.mate.mate_api.application.port.out.adminaccount

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminCredential
import java.time.OffsetDateTime

/** 관리자 비밀번호 행(계정 하나에 0..1개)을 저장한다. 비밀번호 원문은 받지 않고 해시만 받는다. */
interface AdminCredentialPort {
    /**
     * 계정의 비밀번호를 임시 비밀번호로 덮어쓴다. 행이 없으면 만든다.
     * 실패 횟수와 잠금도 함께 지우므로, 임시 비밀번호 발급이 잠금 해제를 겸한다.
     * @param adminAccountId 있는 관리자 계정 ID
     * @param passwordHash 임시 비밀번호의 해시
     * @param expiresAt 임시 비밀번호를 쓸 수 있는 마지막 시각
     * @param now 서버가 정한 처리 시각
     */
    fun saveTemporary(
        adminAccountId: Long,
        passwordHash: String,
        expiresAt: OffsetDateTime,
        now: OffsetDateTime,
    )

    /**
     * 로그인 아이디로 계정과 비밀번호 행을 함께 읽고, 비밀번호 행을 거래가 끝날 때까지 잠근다(FOR UPDATE).
     * 같은 계정에 동시에 들어온 로그인은 줄을 서므로 실패 횟수가 빠지지 않는다. 계정 행은 잠그지 않는다.
     * @param loginId 앞뒤 공백을 지우고 소문자로 바꾼 이메일
     * @return 계정과 비밀번호. 계정이 없거나 비밀번호 행이 없으면 null
     */
    fun findByLoginIdForUpdate(loginId: String): AdminLoginCredential?

    /**
     * 같은 거래에서 잠근 비밀번호 행의 실패 횟수와 잠금 시각을 바꾼다. 실패를 지울 때는 0과 null을 넘긴다.
     * @param adminAccountId 잠근 계정 ID
     * @param failedAttemptCount 새 실패 횟수
     * @param lockedUntil 새 잠금 시각. 잠그지 않으면 null
     * @param now 서버가 정한 처리 시각
     */
    fun updateFailures(
        adminAccountId: Long,
        failedAttemptCount: Int,
        lockedUntil: OffsetDateTime?,
        now: OffsetDateTime,
    )

    /**
     * 같은 거래에서 잠근 비밀번호 행을 관리자가 정한 영구 비밀번호로 바꾸고 실패 기록을 지운다.
     * @param adminAccountId 잠근 계정 ID
     * @param passwordHash 새 비밀번호의 해시
     * @param now 서버가 정한 처리 시각
     */
    fun savePermanent(
        adminAccountId: Long,
        passwordHash: String,
        now: OffsetDateTime,
    )
}

/** 로그인 아이디로 찾은 계정과 그 비밀번호다. */
class AdminLoginCredential(
    val account: AdminAccount,
    val credential: AdminCredential,
)

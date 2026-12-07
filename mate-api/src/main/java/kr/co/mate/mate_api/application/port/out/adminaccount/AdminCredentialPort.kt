package kr.co.mate.mate_api.application.port.out.adminaccount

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
}

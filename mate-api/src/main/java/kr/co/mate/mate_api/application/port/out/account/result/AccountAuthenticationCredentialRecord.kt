package kr.co.mate.mate_api.application.port.out.account.result

import kr.co.mate.mate_api.domain.account.enums.AccountStatus

/** 로그인 credential 검증에 필요한 계정 ID, 비밀번호 hash, 상태만 제공한다. */
data class AccountAuthenticationCredentialRecord(
    val accountId: Long,
    val passwordHash: String,
    val status: AccountStatus,
) {
    /** 인증 최소 조회 결과의 BCrypt hash를 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "AccountAuthenticationCredentialRecord(" +
            "accountId=$accountId, passwordHash=[REDACTED], status=$status)"
}

package kr.co.mate.mate_api.application.port.input.auth

import java.util.UUID

/** 사용 가능한 인증 ID와 만료·재발송 대기 시간을 API 계층에 전달한다. */
data class EmailVerificationIssuedResult(
    val verificationId: UUID,
    val expiresInSeconds: Long,
    val resendAfterSeconds: Long,
)

/** 가입 토큰 원문을 API 계층에 전달하되 로그용 문자열에서는 토큰을 숨긴다. */
class EmailVerificationConfirmedResult(
    val signupToken: String,
    val expiresInSeconds: Long,
) {
    /** 로그나 예외 메시지에 signup token 원문이 포함되지 않게 한다. */
    override fun toString(): String = "EmailVerificationConfirmedResult(signupToken=[REDACTED], expiresInSeconds=$expiresInSeconds)"
}

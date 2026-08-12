package kr.co.mate.mate_api.adapter.input.web.auth.response

import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmedResult
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationIssuedResult
import java.util.UUID

/** 발급된 인증 ID와 클라이언트가 지켜야 할 만료·재발송 시간을 반환한다. */
data class EmailVerificationIssuedResponse(
    val verificationId: UUID,
    val expiresInSeconds: Long,
    val resendAfterSeconds: Long,
)

/** 가입 토큰 원문과 남은 유효시간을 반환하되 로그용 문자열에서는 토큰을 숨긴다. */
class EmailVerificationConfirmedResponse(
    val signupToken: String,
    val expiresInSeconds: Long,
) {
    /** 로그나 예외 메시지에 signup token 원문이 포함되지 않게 한다. */
    override fun toString(): String = "EmailVerificationConfirmedResponse(signupToken=[REDACTED], expiresInSeconds=$expiresInSeconds)"
}

/** application 발급 결과를 외부 API 응답 형식으로 변환한다. */
fun EmailVerificationIssuedResult.toResponse() = EmailVerificationIssuedResponse(verificationId, expiresInSeconds, resendAfterSeconds)

/** signup token 비노출 정책을 유지하는 외부 API 응답으로 변환한다. */
fun EmailVerificationConfirmedResult.toResponse() = EmailVerificationConfirmedResponse(signupToken, expiresInSeconds)

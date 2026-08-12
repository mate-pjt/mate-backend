package kr.co.mate.mate_api.adapter.input.web.auth.request

import kr.co.mate.mate_api.application.port.input.auth.SignupCommand

/** 가입 권한과 Account 비밀번호 원문을 HTTP 요청 call scope에서만 보관한다. */
class SignupRequest(
    val signupToken: String,
    val password: String,
) {
    /** 원문 credential을 application 입력으로 전달한다. */
    fun toCommand(): SignupCommand = SignupCommand(signupToken, password)

    /** request logging에서 가입 토큰과 비밀번호 원문을 숨긴다. */
    override fun toString(): String = "SignupRequest(credentials=[REDACTED])"
}

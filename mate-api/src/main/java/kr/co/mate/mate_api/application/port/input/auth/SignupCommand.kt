package kr.co.mate.mate_api.application.port.input.auth

/** HTTP 입력 계층에서 받은 가입 토큰과 비밀번호 원문을 가입 call scope에만 전달한다. */
class SignupCommand(
    val signupToken: String,
    val password: String,
) {
    /** 가입 토큰과 비밀번호가 로그에 노출되지 않게 한다. */
    override fun toString(): String = "SignupCommand(credentials=[REDACTED])"
}

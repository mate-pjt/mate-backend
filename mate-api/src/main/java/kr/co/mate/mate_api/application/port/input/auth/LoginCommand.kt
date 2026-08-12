package kr.co.mate.mate_api.application.port.input.auth

import kr.co.mate.mate_api.domain.auth.vo.LoginPassword

/** 로그인 이메일, 비밀번호 원문과 제한 판정용 요청 IP를 application 계층에 전달한다. */
class LoginCommand(
    val email: String,
    val password: LoginPassword,
    val clientIp: String,
) {
    /** 로그인 비밀번호와 전체 IP가 command 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "LoginCommand(email=$email, credentials=[REDACTED], clientIp=[REDACTED])"
}

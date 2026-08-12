package kr.co.mate.mate_api.adapter.input.web.auth.request

import kr.co.mate.mate_api.application.port.input.auth.LoginCommand
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword

/** 이메일과 비밀번호 원문을 로그인 HTTP 요청 call scope에서만 보관한다. */
class LoginRequest(
    val email: String,
    val password: String,
) {
    /** 정책 위반 비밀번호도 일반 인증 실패로 처리할 수 있는 application 입력으로 변환한다. */
    fun toCommand(clientIp: String): LoginCommand = LoginCommand(email, LoginPassword.of(password), clientIp)

    /** request logging에서 비밀번호 원문을 숨긴다. */
    override fun toString(): String = "LoginRequest(email=$email, password=[REDACTED])"
}

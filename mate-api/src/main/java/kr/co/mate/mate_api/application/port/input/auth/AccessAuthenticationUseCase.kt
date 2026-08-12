package kr.co.mate.mate_api.application.port.input.auth

import java.util.UUID

/** 사용자 access JWT를 현재 Account와 WEB session 상태까지 확인해 인증한다. */
fun interface AccessAuthenticationUseCase {
    /** 원문 JWT를 검증하고 SecurityContext에 넣을 최소 principal을 반환한다. */
    fun authenticate(command: AccessAuthenticationCommand): AccountPrincipal
}

/** 사용자 요청에서 전달된 access JWT를 문자열 출력에 노출하지 않고 운반한다. */
class AccessAuthenticationCommand(
    val accessToken: String,
) {
    /** 예외나 진단 로그에서 JWT 원문이 유출되지 않게 한다. */
    override fun toString(): String = "AccessAuthenticationCommand(accessToken=[REDACTED])"
}

/** 인증된 사용자 요청에 필요한 Account와 로그인 session 식별자만 보관한다. */
data class AccountPrincipal(
    val accountId: Long,
    val loginSessionId: UUID,
)

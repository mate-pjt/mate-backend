package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenVerifyCommand
import kr.co.mate.mate_api.application.port.out.auth.result.VerifiedAccessTokenClaims

/** Access JWT의 key·서명·claim·시간 계약을 검증한다. */
fun interface AccessTokenVerifierPort {
    /** 검증에 성공한 JWT에서 DB 인증에 필요한 식별 claim만 반환한다. */
    fun verify(command: AccessTokenVerifyCommand): VerifiedAccessTokenClaims
}

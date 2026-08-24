package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import java.util.UUID

/** 소셜 가입·refresh token을 안전하게 생성하고 원문 대신 저장할 검증값을 만드는 암호 기능이다. */
interface AuthenticationSecretPort {
    /** 소셜 가입 cookie에만 둘 256비트 원문과 용도 분리된 DB digest를 만든다. */
    fun generateSocialSignupToken(): GeneratedSignupToken

    /** 제출된 소셜 가입 cookie를 검증해 기존 가입 grant와 다른 용도의 digest로 바꾼다. */
    fun digestSocialSignupToken(signupToken: String): String

    /** session ID와 256비트 secret을 결합한 refresh token 및 domain-separated SHA-256 검증값을 만든다. */
    fun generateRefreshToken(sessionId: UUID): GeneratedRefreshToken

    /** 브라우저 cookie 원문을 엄격히 검증하고 session 조회 ID와 비교용 digest로 변환한다. */
    fun parseRefreshToken(value: String): ParsedRefreshToken?

    /** 제출 credential과 저장 digest를 처리 시간이 일정한 방식으로 비교한다. */
    fun matchesRefreshTokenDigest(
        submittedDigest: String,
        expectedDigest: String,
    ): Boolean
}

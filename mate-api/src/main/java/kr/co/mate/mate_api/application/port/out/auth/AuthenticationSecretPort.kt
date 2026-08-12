package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.common.vo.Email
import java.util.UUID

/** 인증번호·가입 토큰·refresh token을 안전하게 생성하고 원문 대신 저장할 검증값을 만드는 암호 기능이다. */
interface AuthenticationSecretPort {
    /** 실행 환경의 언어 설정과 무관한 네 자리 인증번호와 인증 요청별 HMAC 검증값을 만든다. */
    fun generateVerificationCode(
        verificationId: UUID,
        email: Email,
    ): GeneratedVerificationCode

    /** 제출된 인증번호를 다시 HMAC 처리해 DB에 저장된 검증값과 일정한 시간으로 비교한다. */
    fun matchesVerificationCode(
        verificationId: UUID,
        email: Email,
        code: String,
        expectedDigest: String,
    ): Boolean

    /** 제한 종류와 정규화된 이메일 또는 IP를 전용 HMAC 키로 익명화한다. */
    fun digestRateLimitSubject(
        scope: AuthRateLimitScope,
        normalizedSubject: String,
    ): String

    /** 가입 응답에 담을 256비트 무작위 토큰과 DB에 원문 대신 저장할 SHA-256 검증값을 만든다. */
    fun generateSignupToken(): GeneratedSignupToken

    /** 제출된 43자 가입 토큰의 형식을 검증한 뒤 활성 grant 조회에 사용할 SHA-256 검증값을 만든다. */
    fun digestSignupToken(signupToken: String): String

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

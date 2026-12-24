package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.result.ParsedRefreshToken
import java.util.UUID

/** refresh token을 안전하게 생성하고 원문 대신 저장할 검증값을 만드는 암호 기능이다. */
interface AuthenticationSecretPort {
    /** session ID와 256비트 secret을 결합한 refresh token 및 domain-separated SHA-256 검증값을 만든다. */
    fun generateRefreshToken(sessionId: UUID): GeneratedRefreshToken

    /**
     * 갱신할 때 쓸 다음 refresh token을 직전 token과 서버 비밀키로 계산한다.
     *
     * 같은 직전 token은 항상 같은 다음 token이 되므로, 응답을 받지 못했거나 겹쳐 온 갱신에도 이미 발급한 token을 다시 줄 수 있다.
     * 서버 비밀키 없이는 직전 token만으로 다음 token을 알아낼 수 없다.
     *
     * @param currentToken 형식 검증을 통과한 직전 refresh token 원문
     * @return 같은 session의 다음 cookie 원문과 DB에 저장할 검증값
     */
    fun nextRefreshToken(currentToken: String): GeneratedRefreshToken

    /** 브라우저 cookie 원문을 엄격히 검증하고 session 조회 ID와 비교용 digest로 변환한다. */
    fun parseRefreshToken(value: String): ParsedRefreshToken?

    /** 제출 credential과 저장 digest를 처리 시간이 일정한 방식으로 비교한다. */
    fun matchesRefreshTokenDigest(
        submittedDigest: String,
        expectedDigest: String,
    ): Boolean
}

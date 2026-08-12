package kr.co.mate.mate_api.application.port.out.auth.result

import java.util.UUID

/** 로그인 session ID와 256비트 secret으로 만든 cookie 원문 및 DB 저장용 digest를 call scope에서 전달한다. */
class GeneratedRefreshToken(
    val sessionId: UUID,
    val value: String,
    val digest: String,
) {
    /** refresh token 원문과 digest가 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GeneratedRefreshToken(sessionId=$sessionId, credentials=[REDACTED])"
}

/** 검증된 refresh cookie에서 DB 조회용 session ID와 원문 비노출 digest만 전달한다. */
class ParsedRefreshToken(
    val sessionId: UUID,
    val digest: String,
) {
    /** 제출된 refresh credential의 digest를 문자열 출력에서 숨긴다. */
    override fun toString(): String = "ParsedRefreshToken(sessionId=$sessionId, digest=[REDACTED])"
}

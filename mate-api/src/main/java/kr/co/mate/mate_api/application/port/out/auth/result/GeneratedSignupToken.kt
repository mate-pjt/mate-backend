package kr.co.mate.mate_api.application.port.out.auth.result

/** Google callback과 가입 cookie 작성 사이에서만 원문을 보유하는 소셜 가입 토큰이다. */
class GeneratedSignupToken(
    val value: String,
    val digest: String,
) {
    /** 소셜 가입 토큰 원문과 DB 저장용 검증값이 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GeneratedSignupToken([REDACTED])"
}

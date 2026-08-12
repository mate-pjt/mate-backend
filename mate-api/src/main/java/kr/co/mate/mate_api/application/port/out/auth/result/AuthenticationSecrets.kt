package kr.co.mate.mate_api.application.port.out.auth.result

/** 메일을 보내는 동안에만 원문을 보유하는 네 자리 인증번호다. */
class GeneratedVerificationCode(
    val value: String,
    val digest: String,
) {
    /** 인증번호 원문과 DB 저장용 검증값이 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GeneratedVerificationCode([REDACTED])"
}

/** 인증번호 확인 응답을 만드는 동안에만 원문을 보유하는 가입 토큰이다. */
class GeneratedSignupToken(
    val value: String,
    val digest: String,
) {
    /** 가입 토큰 원문과 DB 저장용 검증값이 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GeneratedSignupToken([REDACTED])"
}

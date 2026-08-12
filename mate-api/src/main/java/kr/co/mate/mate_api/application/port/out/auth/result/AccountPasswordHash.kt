package kr.co.mate.mate_api.application.port.out.auth.result

/** Account 저장 계층까지 전달되는 BCrypt hash가 기본 문자열 출력으로 노출되지 않게 감싼다. */
class AccountPasswordHash(
    val value: String,
) {
    /** 비밀번호 hash도 credential이므로 로그에 원문을 출력하지 않는다. */
    override fun toString(): String = "AccountPasswordHash([REDACTED])"
}

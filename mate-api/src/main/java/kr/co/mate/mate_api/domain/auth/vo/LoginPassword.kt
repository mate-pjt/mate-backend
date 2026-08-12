package kr.co.mate.mate_api.domain.auth.vo

/** 로그인 원문을 정책 위반 여부와 무관하게 보유하고 문자열 출력에서는 숨긴다. */
class LoginPassword private constructor(
    val value: String,
    val policySatisfied: Boolean,
) {
    /** 로그인 비밀번호 원문이 로그나 예외 문자열에 포함되지 않게 한다. */
    override fun toString(): String = "LoginPassword([REDACTED])"

    companion object {
        /** 가입 정책 위반 입력도 일반 로그인 실패로 처리할 수 있도록 예외 없이 생성한다. */
        fun of(value: String): LoginPassword = LoginPassword(value, AccountPassword.isPolicySatisfied(value))
    }
}

package kr.co.mate.mate_api.application.port.input.auth

/** Refresh cookie로 같은 WEB session의 credential과 access JWT를 회전하는 입력 경계다. */
fun interface RefreshUseCase {
    /** 제출 credential을 검증하고 성공한 session에 새 refresh credential과 access JWT를 발급한다. */
    fun refresh(command: RefreshCommand): RefreshResult
}

/** Refresh cookie 소유자가 현재 WEB session을 명시적으로 종료하는 입력 경계다. */
fun interface LogoutUseCase {
    /** cookie가 없거나 유효하지 않아도 외부에는 멱등 성공으로 처리하도록 logout을 시도한다. */
    fun logout(command: LogoutCommand)
}

/** 원문을 로그에 노출하지 않고 refresh use case에 전달한다. */
class RefreshCommand(
    val refreshToken: String?,
) {
    /** refresh cookie 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "RefreshCommand(refreshToken=[REDACTED])"
}

/** 원문을 로그에 노출하지 않고 logout use case에 전달한다. */
class LogoutCommand(
    val refreshToken: String?,
) {
    /** refresh cookie 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "LogoutCommand(refreshToken=[REDACTED])"
}

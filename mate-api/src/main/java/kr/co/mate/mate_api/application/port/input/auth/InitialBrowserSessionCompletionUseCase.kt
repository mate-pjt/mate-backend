package kr.co.mate.mate_api.application.port.input.auth

/** OAuth callback이 만든 초기 WEB session credential을 access 응답으로 완성하는 입력 경계다. */
fun interface InitialBrowserSessionCompletionUseCase {
    /** completion cookie를 검증하되 refresh digest를 회전하지 않고 현재 session 응답을 발급한다. */
    fun complete(command: InitialBrowserSessionCompletionCommand): LoginResult
}

/** completion credential 원문을 application 경계에서 로그에 노출하지 않고 전달한다. */
class InitialBrowserSessionCompletionCommand(
    val completionToken: String?,
) {
    /** completion credential 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "InitialBrowserSessionCompletionCommand(completionToken=[REDACTED])"
}

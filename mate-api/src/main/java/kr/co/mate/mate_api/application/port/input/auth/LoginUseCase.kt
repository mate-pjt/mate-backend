package kr.co.mate.mate_api.application.port.input.auth

/** 이메일과 비밀번호로 기존 WEB session을 교체하고 새 브라우저 credential을 발급한다. */
interface LoginUseCase {
    /** 제한·credential·Account 상태를 검증하고 최종 로그인 결과를 반환한다. */
    fun login(command: LoginCommand): LoginResult
}
